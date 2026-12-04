package com.eshoes.companion

import com.eshoes.companion.ai.ActivityClassifier
import com.eshoes.companion.model.ActivityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class ActivityClassifierTest {

    @Test
    fun classifyVariance_mapsThresholdsAndAdaptivePollingIntervalsCorrectly() {
        val classifier = ActivityClassifier()

        // Stationary (< 0.35): 30s polling, 97% battery saved
        val stationaryLow = classifier.classifyVariance(0.0)
        val stationaryEdge = classifier.classifyVariance(0.34)
        assertEquals(ActivityState.STATIONARY, stationaryLow)
        assertEquals(ActivityState.STATIONARY, stationaryEdge)
        assertEquals(30, stationaryLow.pollingIntervalSeconds)
        assertEquals(97, stationaryLow.batterySavedPercent)

        // Walking (0.35 .. 3.0): 5s polling, 80% battery saved
        val walkingMin = classifier.classifyVariance(0.35)
        val walkingMid = classifier.classifyVariance(1.4)
        val walkingMax = classifier.classifyVariance(3.0)
        assertEquals(ActivityState.WALKING, walkingMin)
        assertEquals(ActivityState.WALKING, walkingMid)
        assertEquals(ActivityState.WALKING, walkingMax)
        assertEquals(5, walkingMid.pollingIntervalSeconds)
        assertEquals(80, walkingMid.batterySavedPercent)

        // Running (> 3.0): 2s polling, 50% battery saved
        val runningEdge = classifier.classifyVariance(3.01)
        val runningHigh = classifier.classifyVariance(6.8)
        assertEquals(ActivityState.RUNNING, runningEdge)
        assertEquals(ActivityState.RUNNING, runningHigh)
        assertEquals(2, runningHigh.pollingIntervalSeconds)
        assertEquals(50, runningHigh.batterySavedPercent)

        // Emergency SOS mode contract: 1s polling, 0% battery saved
        assertEquals(1, ActivityState.SOS.pollingIntervalSeconds)
        assertEquals(0, ActivityState.SOS.batterySavedPercent)
    }

    @Test
    fun slidingWindow_classifiesStationaryWalkingRunningAndRecovery() {
        val classifier = ActivityClassifier()

        // 1. Stationary accelerometer stream (~9.81 m/s^2 gravity with tiny sensor noise)
        var latestState = ActivityState.STATIONARY
        var latestVariance = 0.0
        for (i in 0 until 30) {
            val jitter = if (i % 2 == 0) 0.04f else -0.04f
            val (state, variance) = classifier.onAccelerometerSample(0.02f, -0.01f, 9.81f + jitter)
            latestState = state
            latestVariance = variance
        }
        assertEquals(ActivityState.STATIONARY, latestState)
        assertTrue("Stationary variance should be < 0.35, was $latestVariance", latestVariance < 0.35)
        assertEquals(30, latestState.pollingIntervalSeconds)
        assertEquals(97, latestState.batterySavedPercent)

        // 2. Walking accelerometer stream (sinusoidal vertical cadence ~1.6 m/s^2 amplitude -> variance ~1.28)
        for (i in 0 until 35) {
            val z = (9.81 + 1.6 * sin(i * PI / 4.0)).toFloat()
            val (state, variance) = classifier.onAccelerometerSample(0.25f, 0.15f, z)
            latestState = state
            latestVariance = variance
        }
        assertEquals(ActivityState.WALKING, latestState)
        assertTrue(
            "Walking variance should be in [0.35, 3.0], was $latestVariance",
            latestVariance in 0.35..3.0
        )
        assertEquals(5, latestState.pollingIntervalSeconds)
        assertEquals(80, latestState.batterySavedPercent)

        // 3. Running accelerometer stream (strong stride impact ~3.8 m/s^2 amplitude -> variance ~7.2)
        for (i in 0 until 35) {
            val z = (9.81 + 3.8 * sin(i * PI / 3.0)).toFloat()
            val (state, variance) = classifier.onAccelerometerSample(0.8f, -0.5f, z)
            latestState = state
            latestVariance = variance
        }
        assertEquals(ActivityState.RUNNING, latestState)
        assertTrue("Running variance should be > 3.0, was $latestVariance", latestVariance > 3.0)
        assertEquals(2, latestState.pollingIntervalSeconds)
        assertEquals(50, latestState.batterySavedPercent)

        // 4. Return to Stationary
        for (i in 0 until 35) {
            val (state, variance) = classifier.onAccelerometerSample(0.0f, 0.0f, 9.81f)
            latestState = state
            latestVariance = variance
        }
        assertEquals(ActivityState.STATIONARY, latestState)
        assertTrue("Recovered stationary variance should be < 0.35, was $latestVariance", latestVariance < 0.35)
    }

    @Test
    fun hysteresis_preventsFlickeringOnSingleBriefBump() {
        val classifier = ActivityClassifier(windowSize = 25, hysteresisReadings = 2)

        // Fill window with stationary samples
        repeat(25) {
            classifier.onAccelerometerSample(0f, 0f, 9.81f)
        }
        assertEquals(ActivityState.STATIONARY, classifier.currentState)

        // Single sudden spike pushes variance temporarily above 0.35, but hysteresis requires 2 readings
        val (afterBump, bumpVariance) = classifier.onAccelerometerSample(0f, 0f, 13.8f)
        assertTrue("Bump should push variance above 0.35, was $bumpVariance", bumpVariance > 0.35)
        assertEquals(
            "Single sample bump should not immediately flip state due to hysteresis",
            ActivityState.STATIONARY,
            afterBump
        )
    }

    @Test
    fun reset_clearsWindowAndRestoresStationary() {
        val classifier = ActivityClassifier()
        for (i in 0 until 30) {
            val z = (9.81 + 4.0 * sin(i * PI / 3.0)).toFloat()
            classifier.onAccelerometerSample(0.5f, 0.5f, z)
        }
        assertEquals(ActivityState.RUNNING, classifier.currentState)

        classifier.reset()
        val (state, variance) = classifier.onAccelerometerSample(0f, 0f, 9.81f)

        assertEquals(ActivityState.STATIONARY, state)
        assertEquals(0.0, variance, 1e-6)
    }
}
