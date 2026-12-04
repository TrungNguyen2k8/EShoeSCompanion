package com.eshoes.companion.ai

import com.eshoes.companion.model.ActivityState
import kotlin.math.sqrt

/**
 * Lightweight on-device accelerometer activity classifier for Adaptive Smart GPS polling.
 *
 * Uses a sliding window of accelerometer vector magnitudes sqrt(x^2 + y^2 + z^2) and computes
 * rolling variance to map user motion into optimal GPS intervals:
 * - variance < 0.35  -> STATIONARY (30s, Battery Saver Mode, 97% battery saved)
 * - 0.35 .. 3.0      -> WALKING    (5s, Balanced Mode, 80% battery saved)
 * - variance > 3.0   -> RUNNING    (2s, Active Mode, 50% battery saved)
 *
 * Includes mild hysteresis + boundary deadband to avoid rapid flickering on live sensors.
 */
class ActivityClassifier(
    private val windowSize: Int = DEFAULT_WINDOW_SIZE,
    private val hysteresisReadings: Int = DEFAULT_HYSTERESIS_READINGS
) {
    private val magnitudeWindow = ArrayDeque<Double>(windowSize)

    var currentState: ActivityState = ActivityState.STATIONARY
        private set

    private var pendingState: ActivityState? = null
    private var pendingCount: Int = 0

    @Synchronized
    fun onAccelerometerSample(x: Float, y: Float, z: Float): Pair<ActivityState, Double> {
        val dx = x.toDouble()
        val dy = y.toDouble()
        val dz = z.toDouble()
        val magnitude = sqrt(dx * dx + dy * dy + dz * dz)

        if (magnitudeWindow.size >= windowSize) {
            magnitudeWindow.removeFirst()
        }
        magnitudeWindow.addLast(magnitude)

        val variance = computeWindowVariance()
        if (magnitudeWindow.size < MIN_SAMPLES_FOR_CLASSIFICATION) {
            return currentState to variance
        }

        val candidate = classifyWithDeadband(variance, currentState)
        if (candidate == currentState) {
            pendingState = null
            pendingCount = 0
        } else if (candidate == pendingState) {
            pendingCount++
            if (pendingCount >= hysteresisReadings) {
                currentState = candidate
                pendingState = null
                pendingCount = 0
            }
        } else {
            pendingState = candidate
            pendingCount = 1
            if (hysteresisReadings <= 1) {
                currentState = candidate
                pendingState = null
                pendingCount = 0
            }
        }

        return currentState to variance
    }

    /**
     * Pure stateless variance-to-activity mapping without hysteresis.
     */
    fun classifyVariance(variance: Double): ActivityState = when {
        variance < STATIONARY_VARIANCE_THRESHOLD -> ActivityState.STATIONARY
        variance <= RUNNING_VARIANCE_THRESHOLD -> ActivityState.WALKING
        else -> ActivityState.RUNNING
    }

    @Synchronized
    fun reset() {
        magnitudeWindow.clear()
        currentState = ActivityState.STATIONARY
        pendingState = null
        pendingCount = 0
    }

    private fun computeWindowVariance(): Double {
        val count = magnitudeWindow.size
        if (count < 2) return 0.0

        var sum = 0.0
        for (value in magnitudeWindow) {
            sum += value
        }
        val mean = sum / count

        var squaredDiffSum = 0.0
        for (value in magnitudeWindow) {
            val diff = value - mean
            squaredDiffSum += diff * diff
        }
        return squaredDiffSum / count
    }

    private fun classifyWithDeadband(variance: Double, current: ActivityState): ActivityState {
        return when (current) {
            ActivityState.STATIONARY -> when {
                variance > RUNNING_VARIANCE_THRESHOLD -> ActivityState.RUNNING
                variance >= STATIONARY_VARIANCE_THRESHOLD + STATIONARY_DEADBAND -> ActivityState.WALKING
                else -> ActivityState.STATIONARY
            }

            ActivityState.WALKING -> when {
                variance < STATIONARY_VARIANCE_THRESHOLD - STATIONARY_DEADBAND -> ActivityState.STATIONARY
                variance > RUNNING_VARIANCE_THRESHOLD + RUNNING_DEADBAND -> ActivityState.RUNNING
                else -> ActivityState.WALKING
            }

            ActivityState.RUNNING -> when {
                variance < STATIONARY_VARIANCE_THRESHOLD -> ActivityState.STATIONARY
                variance <= RUNNING_VARIANCE_THRESHOLD - RUNNING_DEADBAND -> ActivityState.WALKING
                else -> ActivityState.RUNNING
            }

            ActivityState.SOS -> classifyVariance(variance)
        }
    }

    companion object {
        const val DEFAULT_WINDOW_SIZE = 25
        const val DEFAULT_HYSTERESIS_READINGS = 2
        const val STATIONARY_VARIANCE_THRESHOLD = 0.35
        const val RUNNING_VARIANCE_THRESHOLD = 3.0

        private const val MIN_SAMPLES_FOR_CLASSIFICATION = 4
        private const val STATIONARY_DEADBAND = 0.04
        private const val RUNNING_DEADBAND = 0.15
    }
}
