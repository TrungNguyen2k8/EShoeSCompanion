package com.eshoes.companion

import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.model.BleConnectionState
import com.eshoes.companion.model.EShoeSUiState
import com.eshoes.companion.model.ShoeLightMode
import com.eshoes.companion.model.resolveEffectiveActivityState
import com.eshoes.companion.model.resolveEffectiveShoeLightMode
import com.eshoes.companion.sensors.BleProtocol
import com.eshoes.companion.sensors.UrbanNoiseSimulator
import com.eshoes.companion.ui.components.SOS_HOLD_DURATION_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EShoeSStateAndLightTest {

    @Test
    fun bleConnectionStateAndUiDefaults_startDisconnectedWithConsumerFriendlyEShoeSCopy() {
        assertEquals("Connected: E-ShoeS", BleConnectionState.CONNECTED.label)
        assertEquals("Connecting: E-ShoeS...", BleConnectionState.CONNECTING.label)
        assertEquals("Disconnected: E-ShoeS", BleConnectionState.DISCONNECTED.label)

        val defaultState = EShoeSUiState()
        assertEquals(BleConnectionState.DISCONNECTED, defaultState.bleState)
        assertEquals(BleProtocol.DEVICE_NAME, defaultState.bleDeviceName)
        assertEquals("E-ShoeS", defaultState.bleDeviceName)
        assertEquals(ShoeLightMode.OFF, defaultState.selectedShoeLightMode)
        assertEquals(ShoeLightMode.OFF, defaultState.effectiveShoeLightMode)
        assertTrue(defaultState.isUsingSimulatedLocation)

        BleConnectionState.entries.forEach { state ->
            assertFalse(state.label.contains("MDBT42Q", ignoreCase = true))
            assertFalse(state.label.contains("dBm", ignoreCase = true))
            assertFalse(state.label.contains("simulat", ignoreCase = true))
            assertFalse(state.label.contains("demo", ignoreCase = true))
        }
    }

    @Test
    fun shoeLightMode_hasExactFiveStatesAndLabels() {
        val expected = listOf(
            ShoeLightMode.OFF to "Off",
            ShoeLightMode.FRONT_LIGHT to "Front Light",
            ShoeLightMode.RGB_360 to "360° RGB",
            ShoeLightMode.NIGHT_FLASH to "Night Flash",
            ShoeLightMode.SOS_FLASH to "SOS Flash"
        )
        assertEquals(expected.size, ShoeLightMode.entries.size)
        expected.forEachIndexed { index, (mode, label) ->
            assertEquals(mode, ShoeLightMode.entries[index])
            assertEquals(label, mode.label)
        }
    }

    @Test
    fun sosLightAndActivityResolution_overridesDuringSosAndRestoresAfterCancel() {
        val nonSosModes = listOf(
            ShoeLightMode.OFF,
            ShoeLightMode.FRONT_LIGHT,
            ShoeLightMode.RGB_360,
            ShoeLightMode.NIGHT_FLASH
        )
        nonSosModes.forEach { selected ->
            assertEquals(
                "SOS must force SOS_FLASH regardless of selected $selected",
                ShoeLightMode.SOS_FLASH,
                resolveEffectiveShoeLightMode(selectedMode = selected, sosActive = true)
            )
            assertEquals(
                "Cancelling SOS must restore $selected",
                selected,
                resolveEffectiveShoeLightMode(selectedMode = selected, sosActive = false)
            )
        }

        listOf(ActivityState.STATIONARY, ActivityState.WALKING, ActivityState.RUNNING).forEach { detected ->
            assertEquals(
                ActivityState.SOS,
                resolveEffectiveActivityState(detectedActivity = detected, sosActive = true)
            )
            assertEquals(
                detected,
                resolveEffectiveActivityState(detectedActivity = detected, sosActive = false)
            )
        }
    }

    @Test
    fun sosHoldDuration_isExactlyThreeSeconds() {
        assertEquals(3000L, SOS_HOLD_DURATION_MS)
    }

    @Test
    fun indoorFallbackMode_producesCleanSamplesWithoutUrbanNoiseSpikes() {
        val simulator = UrbanNoiseSimulator(random = Random(99))
        var ts = 1_700_000_000_000L

        repeat(20) {
            ts += 1_000L
            val sample = simulator.nextSample(
                activityState = ActivityState.WALKING,
                dtSeconds = 1.0,
                timestampMs = ts,
                injectUrbanNoise = false
            )
            assertFalse("Indoor fallback must not inject urban multipath spikes", sample.isInjectedSpike)
            assertTrue(
                "Indoor fallback noise (${sample.noiseOffsetMeters}m) should stay <= 2.8m",
                sample.noiseOffsetMeters <= 2.8 + 1e-6
            )
        }
    }
}
