package com.eshoes.companion.ai

import com.eshoes.companion.model.FilteredGpsResult
import com.eshoes.companion.model.GpsPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 2D Constant-Velocity Kalman Filter in local East-North meter coordinates paired with
 * velocity-based outlier rejection to suppress 15m–40m urban canyon and semi-indoor
 * GPS multipath spikes.
 *
 * State vector: [x (East m), y (North m), vx (m/s), vy (m/s)]
 */
class GpsNoiseFilter(
    private val maxVelocityMps: Double = MAX_HUMAN_VELOCITY_MPS,
    private val maxSuddenJumpMeters: Double = MAX_SUDDEN_JUMP_METERS,
    private val processAccelNoiseMps2: Double = DEFAULT_PROCESS_ACCEL_NOISE,
    private val metricsWindowSize: Int = METRICS_WINDOW_SIZE
) {
    private var initialized: Boolean = false
    private var anchorLat: Double = 0.0
    private var anchorLon: Double = 0.0
    private var cosAnchorLat: Double = 1.0

    // State vector [x, y, vx, vy]
    private val state = DoubleArray(4)

    // 4x4 error covariance matrix P
    private var p = Array(4) { DoubleArray(4) }

    private var lastTimestampMs: Long = 0L
    private var lastAcceptedTimestampMs: Long = 0L
    private var lastAcceptedX: Double = 0.0
    private var lastAcceptedY: Double = 0.0
    private var lastRawPoint: GpsPoint? = null
    private var lastFilteredPoint: GpsPoint? = null

    private var consecutiveRejections: Int = 0
    private val recentRejectedLocal = ArrayDeque<Pair<Double, Double>>()

    // Rolling error windows for live accuracy improvement telemetry
    private val rawDeviationWindow = ArrayDeque<Double>()
    private val filteredSmoothnessWindow = ArrayDeque<Double>()

    @Synchronized
    fun reset() {
        initialized = false
        anchorLat = 0.0
        anchorLon = 0.0
        cosAnchorLat = 1.0
        state.fill(0.0)
        p = Array(4) { DoubleArray(4) }
        lastTimestampMs = 0L
        lastAcceptedTimestampMs = 0L
        lastAcceptedX = 0.0
        lastAcceptedY = 0.0
        lastRawPoint = null
        lastFilteredPoint = null
        consecutiveRejections = 0
        recentRejectedLocal.clear()
        rawDeviationWindow.clear()
        filteredSmoothnessWindow.clear()
    }

    @Synchronized
    fun process(rawPoint: GpsPoint): FilteredGpsResult {
        if (!initialized) {
            return initializeWithAnchor(rawPoint)
        }

        val prevRaw = lastRawPoint ?: rawPoint
        val prevFiltered = lastFilteredPoint ?: rawPoint
        val rawJumpMeters = haversineMeters(
            prevRaw.latitude,
            prevRaw.longitude,
            rawPoint.latitude,
            rawPoint.longitude
        )

        val dtSeconds = ((rawPoint.timestampMs - lastTimestampMs) / 1000.0)
            .coerceIn(MIN_DT_SECONDS, MAX_DT_SECONDS)

        // 1. Kalman Predict Step: x_k|k-1 = F * x_k-1, P_k|k-1 = F * P * F^T + Q
        val f = buildTransitionMatrix(dtSeconds)
        val q = buildProcessNoiseMatrix(dtSeconds)

        val xPred = state[0] + state[2] * dtSeconds
        val yPred = state[1] + state[3] * dtSeconds
        val vxPred = state[2]
        val vyPred = state[3]

        val pPred = add4x4(multiply4x4(multiply4x4(f, p), transpose4x4(f)), q)

        // Convert incoming GPS measurement into local East-North meters relative to anchor
        val (measX, measY) = toLocalMeters(rawPoint.latitude, rawPoint.longitude)

        // 2. Velocity & Multipath Outlier Detection against predicted position
        val innovX = measX - xPred
        val innovY = measY - yPred
        val innovationMeters = hypot(innovX, innovY)

        val elapsedSinceAccepted = ((rawPoint.timestampMs - lastAcceptedTimestampMs) / 1000.0)
            .coerceAtLeast(dtSeconds)
        val distFromLastAccepted = hypot(measX - lastAcceptedX, measY - lastAcceptedY)
        val velocityFromLastAccepted = distFromLastAccepted / elapsedSinceAccepted
        val effectiveVelocityWindow = elapsedSinceAccepted.coerceAtMost(dtSeconds * 3.0)
        val impliedVelocityMps = innovationMeters / effectiveVelocityWindow

        val allowedJumpMeters = if (dtSeconds <= SMALL_INTERVAL_SECONDS) {
            maxSuddenJumpMeters
        } else {
            maxSuddenJumpMeters + (dtSeconds - SMALL_INTERVAL_SECONDS) * 3.0
        }

        val isOutlier =
            (impliedVelocityMps > maxVelocityMps && velocityFromLastAccepted > maxVelocityMps * 0.75) ||
                (innovationMeters > allowedJumpMeters)

        val isOutlierRejected: Boolean
        val postCorrectionResidualMeters: Double

        if (isOutlier && !shouldReanchorAfterSustainedCluster(measX, measY)) {
            // Reject wild multipath spike: propagate smoothly via damped Kalman prediction
            isOutlierRejected = true
            consecutiveRejections++
            recordRejectedMeasurement(measX, measY)

            state[0] = xPred
            state[1] = yPred
            // Coast smoothly at predicted velocity through short spikes; damp gently only on
            // sustained rejections so stationary noise never drifts while walking never lags.
            val damping = if (consecutiveRejections >= 3) 0.90 else REJECTION_VELOCITY_DAMPING
            state[2] = vxPred * damping
            state[3] = vyPred * damping

            // Keep covariance bounded during rejected ticks
            p = clampCovariance(pPred)
            postCorrectionResidualMeters = 0.0
        } else {
            // Accept measurement (or cleanly re-anchor if user truly relocated after prolonged gap)
            isOutlierRejected = false
            consecutiveRejections = 0
            recentRejectedLocal.clear()

            if (isOutlier) {
                // Coherent sustained relocation (e.g., exiting indoor tunnel): snap safely
                state[0] = measX
                state[1] = measY
                state[2] = 0.0
                state[3] = 0.0
                p = initialCovariance(rawPoint.accuracyMeters)
                postCorrectionResidualMeters = 0.0
            } else {
                // 3. Standard 2D Kalman Measurement Update (Joseph stabilized form)
                // Convert 2D horizontal radial accuracy into per-axis 1-sigma (sigma_1d = r / sqrt(2))
                val measSigma = rawPoint.accuracyMeters.toDouble().coerceIn(3.5, 16.0) * INV_SQRT_2
                val rVar = measSigma * measSigma

                val s00 = pPred[0][0] + rVar
                val s01 = pPred[0][1]
                val s10 = pPred[1][0]
                val s11 = pPred[1][1] + rVar

                val det = (s00 * s11 - s01 * s10).coerceAtLeast(1e-9)
                val invS00 = s11 / det
                val invS01 = -s01 / det
                val invS10 = -s10 / det
                val invS11 = s00 / det

                // Kalman gain K = P_pred * H^T * S^-1 (4x2 matrix since H selects [x, y])
                val k = Array(4) { DoubleArray(2) }
                for (row in 0 until 4) {
                    val pRow0 = pPred[row][0]
                    val pRow1 = pPred[row][1]
                    k[row][0] = pRow0 * invS00 + pRow1 * invS10
                    k[row][1] = pRow0 * invS01 + pRow1 * invS11
                }

                val dx = k[0][0] * innovX + k[0][1] * innovY
                val dy = k[1][0] * innovX + k[1][1] * innovY
                val dvx = k[2][0] * innovX + k[2][1] * innovY
                val dvy = k[3][0] * innovX + k[3][1] * innovY

                state[0] = xPred + dx
                state[1] = yPred + dy
                state[2] = vxPred + dvx
                state[3] = vyPred + dvy

                clampStateVelocity()

                // Joseph covariance update: P = (I - K*H) * P_pred * (I - K*H)^T + K * R * K^T
                val iMinusKH = Array(4) { row ->
                    DoubleArray(4) { col ->
                        val identity = if (row == col) 1.0 else 0.0
                        val kh = when (col) {
                            0 -> k[row][0]
                            1 -> k[row][1]
                            else -> 0.0
                        }
                        identity - kh
                    }
                }
                val temp = multiply4x4(multiply4x4(iMinusKH, pPred), transpose4x4(iMinusKH))
                for (r in 0 until 4) {
                    for (c in 0 until 4) {
                        temp[r][c] += (k[r][0] * k[c][0] + k[r][1] * k[c][1]) * rVar
                    }
                }
                p = clampCovariance(temp)

                postCorrectionResidualMeters = hypot(dx, dy)
            }

            lastAcceptedTimestampMs = rawPoint.timestampMs
            lastAcceptedX = state[0]
            lastAcceptedY = state[1]
        }

        val (filteredLat, filteredLon) = toLatLon(state[0], state[1])
        val estimatedAccuracy = sqrt((p[0][0] + p[1][1]).coerceAtLeast(1.0))
            .toFloat()
            .coerceIn(1.2f, 15.0f)

        val filteredPoint = GpsPoint(
            latitude = filteredLat,
            longitude = filteredLon,
            accuracyMeters = estimatedAccuracy,
            timestampMs = rawPoint.timestampMs
        )

        val filteredStepMeters = haversineMeters(
            prevFiltered.latitude,
            prevFiltered.longitude,
            filteredPoint.latitude,
            filteredPoint.longitude
        )

        val rawDeviationMeters = haversineMeters(
            rawPoint.latitude,
            rawPoint.longitude,
            filteredPoint.latitude,
            filteredPoint.longitude
        )

        appendMetric(rawDeviationWindow, rawDeviationMeters)
        appendMetric(filteredSmoothnessWindow, postCorrectionResidualMeters)

        lastTimestampMs = rawPoint.timestampMs
        lastRawPoint = rawPoint
        lastFilteredPoint = filteredPoint

        return FilteredGpsResult(
            rawPoint = rawPoint,
            filteredPoint = filteredPoint,
            isOutlierRejected = isOutlierRejected,
            rawJumpMeters = rawJumpMeters,
            filteredStepMeters = filteredStepMeters,
            rawJitterAvgMeters = rawDeviationWindow.averageOrZero(),
            filteredSmoothnessMeters = filteredSmoothnessWindow.averageOrZero()
        )
    }

    private fun initializeWithAnchor(anchor: GpsPoint): FilteredGpsResult {
        initialized = true
        anchorLat = anchor.latitude
        anchorLon = anchor.longitude
        cosAnchorLat = max(1e-6, cos(Math.toRadians(anchorLat)))

        state[0] = 0.0
        state[1] = 0.0
        state[2] = 0.0
        state[3] = 0.0
        p = initialCovariance(anchor.accuracyMeters)

        lastTimestampMs = anchor.timestampMs
        lastAcceptedTimestampMs = anchor.timestampMs
        lastAcceptedX = 0.0
        lastAcceptedY = 0.0
        lastRawPoint = anchor
        lastFilteredPoint = anchor
        consecutiveRejections = 0
        recentRejectedLocal.clear()

        return FilteredGpsResult(
            rawPoint = anchor,
            filteredPoint = anchor,
            isOutlierRejected = false,
            rawJumpMeters = 0.0,
            filteredStepMeters = 0.0,
            rawJitterAvgMeters = 0.0,
            filteredSmoothnessMeters = 0.0
        )
    }

    private fun initialCovariance(accuracyMeters: Float): Array<DoubleArray> {
        val posVar = (accuracyMeters.toDouble().coerceIn(3.0, 15.0) * INV_SQRT_2).pow(2)
        val velVar = 0.85
        return arrayOf(
            doubleArrayOf(posVar, 0.0, 0.0, 0.0),
            doubleArrayOf(0.0, posVar, 0.0, 0.0),
            doubleArrayOf(0.0, 0.0, velVar, 0.0),
            doubleArrayOf(0.0, 0.0, 0.0, velVar)
        )
    }

    private fun buildTransitionMatrix(dt: Double): Array<DoubleArray> = arrayOf(
        doubleArrayOf(1.0, 0.0, dt, 0.0),
        doubleArrayOf(0.0, 1.0, 0.0, dt),
        doubleArrayOf(0.0, 0.0, 1.0, 0.0),
        doubleArrayOf(0.0, 0.0, 0.0, 1.0)
    )

    private fun buildProcessNoiseMatrix(dt: Double): Array<DoubleArray> {
        val q = processAccelNoiseMps2 * processAccelNoiseMps2
        val dt2 = dt * dt
        val dt3 = dt2 * dt
        val dt4 = dt2 * dt2

        val qPos = 0.25 * dt4 * q
        val qPosVel = 0.5 * dt3 * q
        val qVel = dt2 * q

        return arrayOf(
            doubleArrayOf(qPos, 0.0, qPosVel, 0.0),
            doubleArrayOf(0.0, qPos, 0.0, qPosVel),
            doubleArrayOf(qPosVel, 0.0, qVel, 0.0),
            doubleArrayOf(0.0, qPosVel, 0.0, qVel)
        )
    }

    private fun clampStateVelocity() {
        val speed = hypot(state[2], state[3])
        if (speed > MAX_STATE_SPEED_MPS && speed > 1e-6) {
            val scale = MAX_STATE_SPEED_MPS / speed
            state[2] *= scale
            state[3] *= scale
        }
    }

    private fun clampCovariance(matrix: Array<DoubleArray>): Array<DoubleArray> {
        val maxPosVar = 64.0
        val maxVelVar = 4.0
        matrix[0][0] = matrix[0][0].coerceIn(0.5, maxPosVar)
        matrix[1][1] = matrix[1][1].coerceIn(0.5, maxPosVar)
        matrix[2][2] = matrix[2][2].coerceIn(0.05, maxVelVar)
        matrix[3][3] = matrix[3][3].coerceIn(0.05, maxVelVar)

        val maxCrossX = 0.95 * sqrt(matrix[0][0] * matrix[2][2])
        val crossX = ((matrix[0][2] + matrix[2][0]) * 0.5).coerceIn(-maxCrossX, maxCrossX)
        matrix[0][2] = crossX
        matrix[2][0] = crossX

        val maxCrossY = 0.95 * sqrt(matrix[1][1] * matrix[3][3])
        val crossY = ((matrix[1][3] + matrix[3][1]) * 0.5).coerceIn(-maxCrossY, maxCrossY)
        matrix[1][3] = crossY
        matrix[3][1] = crossY

        return matrix
    }

    private fun recordRejectedMeasurement(x: Double, y: Double) {
        if (recentRejectedLocal.size >= REANCHOR_CLUSTER_COUNT) {
            recentRejectedLocal.removeFirst()
        }
        recentRejectedLocal.addLast(x to y)
    }

    /**
     * Re-anchors only if many consecutive measurements were rejected AND they cluster tightly
     * around a real new location (unlike random multipath spikes that scatter wildly).
     */
    private fun shouldReanchorAfterSustainedCluster(measX: Double, measY: Double): Boolean {
        if (consecutiveRejections < REANCHOR_CLUSTER_COUNT || recentRejectedLocal.size < REANCHOR_CLUSTER_COUNT) {
            return false
        }
        return recentRejectedLocal.all { (rx, ry) ->
            hypot(measX - rx, measY - ry) <= REANCHOR_CLUSTER_RADIUS_METERS
        }
    }

    private fun toLocalMeters(lat: Double, lon: Double): Pair<Double, Double> {
        val northY = EARTH_RADIUS_METERS * Math.toRadians(lat - anchorLat)
        val eastX = EARTH_RADIUS_METERS * cosAnchorLat * Math.toRadians(lon - anchorLon)
        return eastX to northY
    }

    private fun toLatLon(eastX: Double, northY: Double): Pair<Double, Double> {
        val lat = anchorLat + Math.toDegrees(northY / EARTH_RADIUS_METERS)
        val lon = anchorLon + Math.toDegrees(eastX / (EARTH_RADIUS_METERS * cosAnchorLat))
        return lat to lon
    }

    private fun appendMetric(window: ArrayDeque<Double>, value: Double) {
        if (window.size >= metricsWindowSize) {
            window.removeFirst()
        }
        window.addLast(value)
    }

    private fun ArrayDeque<Double>.averageOrZero(): Double {
        if (isEmpty()) return 0.0
        var sum = 0.0
        for (v in this) sum += v
        return sum / size
    }

    private fun multiply4x4(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray> {
        val result = Array(4) { DoubleArray(4) }
        for (i in 0 until 4) {
            for (k in 0 until 4) {
                val aik = a[i][k]
                if (aik != 0.0) {
                    for (j in 0 until 4) {
                        result[i][j] += aik * b[k][j]
                    }
                }
            }
        }
        return result
    }

    private fun transpose4x4(a: Array<DoubleArray>): Array<DoubleArray> =
        Array(4) { i -> DoubleArray(4) { j -> a[j][i] } }

    private fun add4x4(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray> =
        Array(4) { i -> DoubleArray(4) { j -> a[i][j] + b[i][j] } }

    companion object {
        const val EARTH_RADIUS_METERS = 6_371_000.0
        const val MAX_HUMAN_VELOCITY_MPS = 10.5
        const val MAX_SUDDEN_JUMP_METERS = 14.0
        const val DEFAULT_PROCESS_ACCEL_NOISE = 0.38
        const val METRICS_WINDOW_SIZE = 20

        private const val INV_SQRT_2 = 0.7071067811865476
        private const val MIN_DT_SECONDS = 0.2
        private const val MAX_DT_SECONDS = 60.0
        private const val SMALL_INTERVAL_SECONDS = 3.0
        private const val MAX_STATE_SPEED_MPS = 6.5
        private const val REJECTION_VELOCITY_DAMPING = 0.98
        private const val REANCHOR_CLUSTER_COUNT = 8
        private const val REANCHOR_CLUSTER_RADIUS_METERS = 8.0

        /**
         * Computes accurate great-circle distance in meters using the Haversine formula.
         */
        fun haversineMeters(
            lat1: Double,
            lon1: Double,
            lat2: Double,
            lon2: Double
        ): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val rLat1 = Math.toRadians(lat1)
            val rLat2 = Math.toRadians(lat2)
            val sinLat = sin(dLat / 2.0)
            val sinLon = sin(dLon / 2.0)
            val a = sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon
            val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
            return EARTH_RADIUS_METERS * c
        }
    }
}
