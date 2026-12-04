package com.eshoes.companion.sensors

import com.eshoes.companion.ai.GpsNoiseFilter
import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.model.GpsPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * Result of one simulated urban GPS step, providing both the noisy raw fix and the
 * underlying clean ground-truth position for evaluation and testing.
 */
data class SimulatedGpsSample(
    val rawPoint: GpsPoint,
    val truePoint: GpsPoint,
    val isInjectedSpike: Boolean,
    val noiseOffsetMeters: Double,
    val simulatedAccelVariance: Double
)

/**
 * Simulates a smooth campus/urban pedestrian walking or running loop and injects realistic
 * urban canyon multipath GPS spikes (15m–40m on ~45% of fixes, 3m–8m baseline jitter on others)
 * so presenters can demonstrate the AI Kalman filter live indoors.
 */
class UrbanNoiseSimulator(
    private val random: Random = Random.Default
) {
    private var anchorLat: Double = DEFAULT_LAT
    private var anchorLon: Double = DEFAULT_LON
    private var cosAnchorLat: Double = cos(Math.toRadians(DEFAULT_LAT))

    // Parametric angle along the smooth scenic oval loop (radians)
    private var loopAngleRad: Double = 0.0
    private var emittedCount: Int = 0

    // Center of loop is offset south of anchor so loop starts right at (anchorLat, anchorLon)
    private val radiusEastMeters: Double = 58.0
    private val radiusNorthMeters: Double = 40.0

    @Synchronized
    fun setAnchor(latitude: Double, longitude: Double) {
        anchorLat = latitude
        anchorLon = longitude
        cosAnchorLat = max(1e-6, cos(Math.toRadians(anchorLat)))
        loopAngleRad = 0.0
        emittedCount = 0
    }

    @Synchronized
    fun reset(keepAnchor: Boolean = true) {
        if (!keepAnchor) {
            anchorLat = DEFAULT_LAT
            anchorLon = DEFAULT_LON
            cosAnchorLat = max(1e-6, cos(Math.toRadians(anchorLat)))
        }
        loopAngleRad = 0.0
        emittedCount = 0
    }

    @Synchronized
    fun currentTruePoint(timestampMs: Long = System.currentTimeMillis()): GpsPoint {
        val (eastMeters, northMeters) = loopPositionMeters(loopAngleRad)
        val (lat, lon) = offsetToLatLon(eastMeters, northMeters)
        return GpsPoint(
            latitude = lat,
            longitude = lon,
            accuracyMeters = 3.5f,
            timestampMs = timestampMs
        )
    }

    /**
     * Advances the pedestrian along the smooth loop by [dtSeconds] according to [activityState]
     * and generates a noisy GPS fix.
     */
    @Synchronized
    fun nextSample(
        activityState: ActivityState,
        dtSeconds: Double,
        timestampMs: Long = System.currentTimeMillis(),
        injectUrbanNoise: Boolean = true,
        forceCleanAnchor: Boolean = false
    ): SimulatedGpsSample {
        val stepIndex = emittedCount++
        val speedMps = speedForActivity(activityState)

        if (stepIndex > 0 && speedMps > 0.0) {
            // Instantaneous arc speed dS/dTheta along ellipse
            val dxDTheta = radiusEastMeters * cos(loopAngleRad)
            val dyDTheta = -radiusNorthMeters * sin(loopAngleRad)
            val arcRate = kotlin.math.hypot(dxDTheta, dyDTheta).coerceAtLeast(10.0)
            val deltaTheta = (speedMps * dtSeconds) / arcRate
            loopAngleRad = (loopAngleRad + deltaTheta) % (2.0 * PI)
        }

        val (trueEast, trueNorth) = loopPositionMeters(loopAngleRad)
        val (trueLat, trueLon) = offsetToLatLon(trueEast, trueNorth)
        val truePoint = GpsPoint(
            latitude = trueLat,
            longitude = trueLon,
            accuracyMeters = 3.5f,
            timestampMs = timestampMs
        )

        val isSpike: Boolean
        val noiseMagnitudeMeters: Double

        if (forceCleanAnchor || stepIndex == 0) {
            isSpike = false
            noiseMagnitudeMeters = 0.0
        } else if (injectUrbanNoise) {
            // Guarantee vivid demo contrast during initial warmup frames while maintaining ~45% spike rate
            val shouldSpike = when (stepIndex) {
                2, 4 -> true
                1, 3 -> false
                else -> random.nextDouble() < SPIKE_PROBABILITY
            }
            if (shouldSpike) {
                isSpike = true
                noiseMagnitudeMeters = random.nextDouble(MIN_SPIKE_METERS, MAX_SPIKE_METERS)
            } else {
                isSpike = false
                noiseMagnitudeMeters = random.nextDouble(MIN_BASELINE_JITTER_METERS, MAX_BASELINE_JITTER_METERS)
            }
        } else {
            isSpike = false
            noiseMagnitudeMeters = random.nextDouble(0.8, 2.8)
        }

        val bearingRad = random.nextDouble(0.0, 2.0 * PI)
        val noisyEast = trueEast + noiseMagnitudeMeters * cos(bearingRad)
        val noisyNorth = trueNorth + noiseMagnitudeMeters * sin(bearingRad)
        val (rawLat, rawLon) = offsetToLatLon(noisyEast, noisyNorth)

        val reportedAccuracy = if (isSpike) {
            random.nextDouble(14.0, 32.0).toFloat()
        } else if (injectUrbanNoise) {
            random.nextDouble(5.0, 9.5).toFloat()
        } else {
            random.nextDouble(3.2, 5.5).toFloat()
        }

        val rawPoint = GpsPoint(
            latitude = rawLat,
            longitude = rawLon,
            accuracyMeters = reportedAccuracy,
            timestampMs = timestampMs
        )

        return SimulatedGpsSample(
            rawPoint = rawPoint,
            truePoint = truePoint,
            isInjectedSpike = isSpike,
            noiseOffsetMeters = noiseMagnitudeMeters,
            simulatedAccelVariance = simulatedAccelVariance(activityState)
        )
    }

    fun simulatedAccelVariance(activityState: ActivityState): Double = when (activityState) {
        ActivityState.STATIONARY -> random.nextDouble(0.04, 0.14)
        ActivityState.WALKING -> random.nextDouble(0.95, 1.85)
        ActivityState.RUNNING -> random.nextDouble(4.4, 7.6)
        ActivityState.SOS -> random.nextDouble(2.0, 4.2)
    }

    private fun speedForActivity(activityState: ActivityState): Double = when (activityState) {
        ActivityState.STATIONARY -> 0.0
        ActivityState.WALKING -> WALKING_SPEED_MPS
        ActivityState.RUNNING -> RUNNING_SPEED_MPS
        ActivityState.SOS -> SOS_SPEED_MPS
    }

    /**
     * At theta = 0, position is (0, 0) (exact anchor), curving East and South-East in a smooth loop.
     */
    private fun loopPositionMeters(theta: Double): Pair<Double, Double> {
        val east = radiusEastMeters * sin(theta)
        val north = radiusNorthMeters * (cos(theta) - 1.0)
        return east to north
    }

    private fun offsetToLatLon(eastMeters: Double, northMeters: Double): Pair<Double, Double> {
        val lat = anchorLat + Math.toDegrees(northMeters / GpsNoiseFilter.EARTH_RADIUS_METERS)
        val lon = anchorLon + Math.toDegrees(
            eastMeters / (GpsNoiseFilter.EARTH_RADIUS_METERS * cosAnchorLat)
        )
        return lat to lon
    }

    companion object {
        // Stanford Engineering Quad scenic campus loop anchor
        const val DEFAULT_LAT = 37.4275
        const val DEFAULT_LON = -122.1697

        const val WALKING_SPEED_MPS = 1.4
        const val RUNNING_SPEED_MPS = 3.2
        const val SOS_SPEED_MPS = 1.8

        const val SPIKE_PROBABILITY = 0.45
        const val MIN_SPIKE_METERS = 15.0
        const val MAX_SPIKE_METERS = 40.0
        const val MIN_BASELINE_JITTER_METERS = 3.0
        const val MAX_BASELINE_JITTER_METERS = 8.0
    }
}
