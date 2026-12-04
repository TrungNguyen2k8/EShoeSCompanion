package com.eshoes.companion

import com.eshoes.companion.ai.GpsNoiseFilter
import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.model.GpsPoint
import com.eshoes.companion.sensors.UrbanNoiseSimulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.random.Random

class GpsNoiseFilterTest {

    @Test
    fun haversineDistance_computesAccurateMeters() {
        val baseLat = 37.4275
        val baseLon = -122.1697

        assertEquals(0.0, GpsNoiseFilter.haversineMeters(baseLat, baseLon, baseLat, baseLon), 1e-6)

        // Offset 100 meters north
        val dLat = Math.toDegrees(100.0 / GpsNoiseFilter.EARTH_RADIUS_METERS)
        val northDist = GpsNoiseFilter.haversineMeters(baseLat, baseLon, baseLat + dLat, baseLon)
        assertEquals(100.0, northDist, 0.5)

        // Offset 50 meters east
        val dLon = Math.toDegrees(
            50.0 / (GpsNoiseFilter.EARTH_RADIUS_METERS * cos(Math.toRadians(baseLat)))
        )
        val eastDist = GpsNoiseFilter.haversineMeters(baseLat, baseLon, baseLat, baseLon + dLon)
        assertEquals(50.0, eastDist, 0.5)
    }

    @Test
    fun urbanMultipathSpikes_areRejectedAndFilteredSmoothnessIsMuchLowerThanRawJitter() {
        val filter = GpsNoiseFilter()
        val simulator = UrbanNoiseSimulator(random = Random(42))

        var timestampMs = 1_700_000_000_000L
        val stepMs = 1_200L
        var injectedSpikes = 0
        var rejectedOutliers = 0
        val rawErrorsToTruth = mutableListOf<Double>()
        val filteredErrorsToTruth = mutableListOf<Double>()
        var lastResult = filter.process(
            simulator.nextSample(
                activityState = ActivityState.WALKING,
                dtSeconds = stepMs / 1000.0,
                timestampMs = timestampMs,
                injectUrbanNoise = true,
                forceCleanAnchor = true
            ).rawPoint
        )

        repeat(45) {
            timestampMs += stepMs
            val sample = simulator.nextSample(
                activityState = ActivityState.WALKING,
                dtSeconds = stepMs / 1000.0,
                timestampMs = timestampMs,
                injectUrbanNoise = true
            )
            if (sample.isInjectedSpike) {
                injectedSpikes++
            }

            lastResult = filter.process(sample.rawPoint)
            if (lastResult.isOutlierRejected) {
                rejectedOutliers++
            }

            rawErrorsToTruth.add(
                GpsNoiseFilter.haversineMeters(
                    sample.rawPoint.latitude,
                    sample.rawPoint.longitude,
                    sample.truePoint.latitude,
                    sample.truePoint.longitude
                )
            )
            filteredErrorsToTruth.add(
                GpsNoiseFilter.haversineMeters(
                    lastResult.filteredPoint.latitude,
                    lastResult.filteredPoint.longitude,
                    sample.truePoint.latitude,
                    sample.truePoint.longitude
                )
            )
        }

        val meanRawTrueError = rawErrorsToTruth.average()
        val meanFilteredTrueError = filteredErrorsToTruth.average()

        assertTrue(
            "Expected at least 12 injected 15m-40m spikes, got $injectedSpikes",
            injectedSpikes >= 12
        )
        assertTrue(
            "Expected Kalman outlier rejection to reject most spikes, rejected=$rejectedOutliers of $injectedSpikes",
            rejectedOutliers >= (injectedSpikes * 0.75).toInt()
        )
        assertTrue(
            "Expected raw jitter avg (${lastResult.rawJitterAvgMeters}m) > 8.0m during urban spikes",
            lastResult.rawJitterAvgMeters > 8.0
        )
        assertTrue(
            "Expected filtered smoothness (${lastResult.filteredSmoothnessMeters}m) to be much lower than raw jitter (${lastResult.rawJitterAvgMeters}m)",
            lastResult.filteredSmoothnessMeters < lastResult.rawJitterAvgMeters * 0.35
        )
        assertTrue(
            "Expected filtered track true error (${meanFilteredTrueError}m) to dramatically outperform raw GPS (${meanRawTrueError}m)",
            meanFilteredTrueError < meanRawTrueError * 0.45 && meanFilteredTrueError < 6.0
        )
    }

    @Test
    fun singleImpossibleMultipathJumpWhileStationary_isRejectedWithMinimalFilteredMovement() {
        val filter = GpsNoiseFilter()
        val baseLat = 37.4275
        val baseLon = -122.1697
        var ts = 1_700_000_000_000L

        // Establish stationary baseline
        repeat(5) {
            val res = filter.process(GpsPoint(baseLat, baseLon, accuracyMeters = 4f, timestampMs = ts))
            assertFalse(res.isOutlierRejected)
            ts += 1_000L
        }

        // Inject a 32-meter multipath spike 1 second later
        val spikeLat = baseLat + Math.toDegrees(32.0 / GpsNoiseFilter.EARTH_RADIUS_METERS)
        val spikeResult = filter.process(
            GpsPoint(spikeLat, baseLon, accuracyMeters = 22f, timestampMs = ts)
        )

        assertTrue("32m jump in 1s must be rejected as an outlier", spikeResult.isOutlierRejected)
        assertTrue("Raw jump should be ~32m, was ${spikeResult.rawJumpMeters}", spikeResult.rawJumpMeters > 30.0)
        assertTrue(
            "Filtered step should remain near 0m when stationary outlier is rejected, was ${spikeResult.filteredStepMeters}",
            spikeResult.filteredStepMeters < 1.5
        )
    }

    @Test
    fun cleanWalkingTrajectory_tracksSmoothlyWithoutFalseOutlierRejections() {
        val filter = GpsNoiseFilter()
        val baseLat = 37.4275
        val baseLon = -122.1697
        val cosLat = cos(Math.toRadians(baseLat))
        var ts = 1_700_000_000_000L
        val speedMps = 1.4

        var lastPoint = GpsPoint(baseLat, baseLon, accuracyMeters = 4f, timestampMs = ts)
        var lastResult = filter.process(lastPoint)
        var rejections = 0

        for (step in 1..20) {
            ts += 1_000L
            val eastMeters = step * speedMps
            val lon = baseLon + Math.toDegrees(eastMeters / (GpsNoiseFilter.EARTH_RADIUS_METERS * cosLat))
            lastPoint = GpsPoint(baseLat, lon, accuracyMeters = 4f, timestampMs = ts)
            lastResult = filter.process(lastPoint)
            if (lastResult.isOutlierRejected) rejections++
        }

        assertEquals("Clean walking trajectory should have zero false rejections", 0, rejections)
        val finalErrorMeters = GpsNoiseFilter.haversineMeters(
            lastResult.filteredPoint.latitude,
            lastResult.filteredPoint.longitude,
            lastPoint.latitude,
            lastPoint.longitude
        )
        assertTrue(
            "Filtered position should track clean walking path within 2.5m, got ${finalErrorMeters}m",
            finalErrorMeters < 2.5
        )
    }

    @Test
    fun reset_reinitializesFilterCleanlyAtNewLocation() {
        val filter = GpsNoiseFilter()
        var ts = 1_700_000_000_000L
        filter.process(GpsPoint(37.4275, -122.1697, timestampMs = ts))
        ts += 1_000L
        filter.process(GpsPoint(37.4278, -122.1697, timestampMs = ts))

        filter.reset()

        ts += 1_000L
        val newLocation = GpsPoint(40.7128, -74.0060, accuracyMeters = 5f, timestampMs = ts)
        val result = filter.process(newLocation)

        assertFalse(result.isOutlierRejected)
        assertEquals(0.0, result.rawJumpMeters, 1e-6)
        assertEquals(0.0, result.filteredStepMeters, 1e-6)
        assertEquals(newLocation.latitude, result.filteredPoint.latitude, 1e-6)
        assertEquals(newLocation.longitude, result.filteredPoint.longitude, 1e-6)
    }
}
