package com.eshoes.companion.viewmodel

import android.app.Application
import android.content.ActivityNotFoundException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eshoes.companion.BuildConfig
import com.eshoes.companion.ai.ActivityClassifier
import com.eshoes.companion.ai.GpsNoiseFilter
import com.eshoes.companion.data.EmergencyContactsRepository
import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.model.AppUpdateUiState
import com.eshoes.companion.model.BleConnectionState
import com.eshoes.companion.model.EShoeSUiState
import com.eshoes.companion.model.FilteredGpsResult
import com.eshoes.companion.model.GpsPoint
import com.eshoes.companion.model.ShoeLightMode
import com.eshoes.companion.model.SosAlertState
import com.eshoes.companion.model.UpdateStatus
import com.eshoes.companion.model.resolveEffectiveActivityState
import com.eshoes.companion.model.resolveEffectiveShoeLightMode
import com.eshoes.companion.sensors.BleProtocol
import com.eshoes.companion.sensors.BleShoeManager
import com.eshoes.companion.sensors.BleShoeStatePacket
import com.eshoes.companion.sensors.SensorLocationManager
import com.eshoes.companion.sensors.UrbanNoiseSimulator
import com.eshoes.companion.update.AppUpdateManager
import com.eshoes.companion.update.UpdateCheckResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Primary MVVM ViewModel coordinating:
 * - Real Android BLE GATT client ([BleShoeManager]) for bidirectional sync with E-ShoeS ESP32
 * - Accelerometer-based adaptive GPS polling engine (30s / 5s / 2s / 1s)
 * - Real FusedLocationProviderClient + indoor coordinate fallback (without urban noise injection)
 * - 2D Kalman Filter + Velocity Outlier Rejection ([GpsNoiseFilter]) under the hood
 * - High-priority Emergency SOS dispatch workflow and SharedPreferences emergency contacts
 */
class EShoeSViewModel(application: Application) : AndroidViewModel(application) {

    private val contactsRepository = EmergencyContactsRepository(application)
    private val gpsNoiseFilter = GpsNoiseFilter()
    private val activityClassifier = ActivityClassifier()
    private val urbanNoiseSimulator = UrbanNoiseSimulator()
    private val bleShoeManager = BleShoeManager(application)
    private val sensorLocationManager = SensorLocationManager(application)
    private val appUpdateManager = AppUpdateManager(application)

    private val _uiState = MutableStateFlow(EShoeSUiState())
    val uiState: StateFlow<EShoeSUiState> = _uiState.asStateFlow()

    private var indoorFallbackJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var lastAccelUiEmitMs: Long = 0L
    private var hasReceivedRealGpsFix: Boolean = false
    private var lastObservedBleStatusEventId: Long = 0L

    init {
        val savedContacts = contactsRepository.getContacts()
        val now = System.currentTimeMillis()

        // Seed initial indoor fallback anchor so the map centers cleanly on first frame
        val anchorPoint = GpsPoint(
            latitude = UrbanNoiseSimulator.DEFAULT_LAT,
            longitude = UrbanNoiseSimulator.DEFAULT_LON,
            accuracyMeters = 4.2f,
            timestampMs = now
        )
        val initialFilterResult = gpsNoiseFilter.process(anchorPoint)
        val hasLocationPerm = sensorLocationManager.hasLocationPermission()

        _uiState.value = EShoeSUiState(
            bleState = BleConnectionState.DISCONNECTED,
            bleDeviceName = BleProtocol.DEVICE_NAME,
            shoeBatteryPercent = BleShoeManager.DEFAULT_BATTERY_PERCENT,
            detectedActivity = ActivityState.STATIONARY,
            effectiveActivity = ActivityState.STATIONARY,
            pollingIntervalSeconds = ActivityState.STATIONARY.pollingIntervalSeconds,
            estimatedBatterySavedPercent = ActivityState.STATIONARY.batterySavedPercent,
            isUsingSimulatedLocation = true,
            locationPermissionGranted = hasLocationPerm,
            filteredTrack = listOf(initialFilterResult.filteredPoint),
            latestFilteredPoint = initialFilterResult.filteredPoint,
            lastFixTimestampMs = now,
            totalUpdatesCount = 1,
            selectedShoeLightMode = ShoeLightMode.OFF,
            effectiveShoeLightMode = ShoeLightMode.OFF,
            sosState = SosAlertState(),
            emergencyContacts = savedContacts,
            showContactsSheet = false,
            statusBannerMessage = null,
            appUpdate = AppUpdateUiState(currentVersion = BuildConfig.VERSION_NAME)
        )

        bleShoeManager.onHardwareStateReceived = { packet ->
            viewModelScope.launch {
                onHardwareStatePacket(packet)
            }
        }
        observeBleTelemetry()
        startAccelerometerMonitoring()

        if (hasLocationPerm) {
            startLiveLocationUpdates(ActivityState.STATIONARY)
        }
        if (bleShoeManager.hasBluetoothPermissions() && bleShoeManager.isBluetoothEnabled()) {
            bleShoeManager.connect(viewModelScope)
        }
        startIndoorFallbackLoopIfNeeded()

        // Silently check GitHub Releases for a newer app version shortly after launch
        viewModelScope.launch {
            delay(AUTO_UPDATE_STARTUP_DELAY_MS)
            checkForAppUpdates(userInitiated = false)
        }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(locationPermissionGranted = granted) }
        if (granted) {
            val activeState = _uiState.value.effectiveActivity
            val started = startLiveLocationUpdates(activeState)
            if (started) {
                _uiState.update {
                    it.copy(
                        statusBannerMessage = "Live GPS active"
                    )
                }
            }
            startIndoorFallbackLoopIfNeeded()
        } else {
            hasReceivedRealGpsFix = false
            sensorLocationManager.stopLocationUpdates()
            _uiState.update {
                it.copy(
                    isUsingSimulatedLocation = true,
                    statusBannerMessage = "Location permission denied — using indoor location"
                )
            }
            startIndoorFallbackLoopIfNeeded()
        }
    }

    fun onBluetoothPermissionResult(granted: Boolean) {
        if (granted) {
            if (bleShoeManager.telemetry.value.connectionState == BleConnectionState.DISCONNECTED) {
                bleShoeManager.connect(viewModelScope)
            }
        } else {
            _uiState.update {
                it.copy(statusBannerMessage = "Allow Bluetooth permission to connect to E-ShoeS")
            }
        }
    }

    fun toggleBleConnection() {
        if (!bleShoeManager.hasBluetoothPermissions()) {
            _uiState.update {
                it.copy(statusBannerMessage = "Allow Bluetooth permission to connect to E-ShoeS")
            }
            return
        }
        bleShoeManager.toggleConnection(viewModelScope)
    }

    fun selectShoeLightMode(mode: ShoeLightMode) {
        val current = _uiState.value
        if (mode == ShoeLightMode.SOS_FLASH) {
            if (!current.sosState.isActive) {
                triggerShoeSos()
            }
            return
        }
        if (current.sosState.isActive) return

        val effective = resolveEffectiveShoeLightMode(
            selectedMode = mode,
            sosActive = false
        )
        _uiState.update {
            it.copy(
                selectedShoeLightMode = mode,
                effectiveShoeLightMode = effective
            )
        }
        bleShoeManager.sendLightMode(mode)
    }

    fun triggerShoeSos() {
        activateSosInternal(sendToHardware = true)
    }

    fun cancelSos() {
        cancelSosInternal(sendToHardware = true, hardwareLightMode = null)
    }

    fun clearTracks() {
        val current = _uiState.value
        val preserveAnchor = current.latestFilteredPoint ?: GpsPoint(
            latitude = UrbanNoiseSimulator.DEFAULT_LAT,
            longitude = UrbanNoiseSimulator.DEFAULT_LON,
            accuracyMeters = 4.0f,
            timestampMs = System.currentTimeMillis()
        )

        gpsNoiseFilter.reset()
        urbanNoiseSimulator.setAnchor(preserveAnchor.latitude, preserveAnchor.longitude)

        _uiState.update {
            it.copy(
                filteredTrack = emptyList(),
                latestFilteredPoint = preserveAnchor,
                totalUpdatesCount = 0,
                statusBannerMessage = "Location trail cleared"
            )
        }
    }

    fun setContactsSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showContactsSheet = visible) }
    }

    fun addEmergencyContact(name: String, phoneNumber: String) {
        val trimmedName = name.trim()
        val trimmedPhone = phoneNumber.trim()
        if (trimmedName.isEmpty() || trimmedPhone.isEmpty()) return

        val updated = contactsRepository.addContact(trimmedName, trimmedPhone)
        _uiState.update {
            it.copy(
                emergencyContacts = updated,
                statusBannerMessage = "Saved emergency contact: $trimmedName"
            )
        }
    }

    fun removeEmergencyContact(contactId: String) {
        val updated = contactsRepository.removeContact(contactId)
        _uiState.update { it.copy(emergencyContacts = updated) }
    }

    fun dismissStatusBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    fun checkForAppUpdates(userInitiated: Boolean = true) {
        val currentUpdate = _uiState.value.appUpdate
        if (currentUpdate.status == UpdateStatus.DOWNLOADING) {
            _uiState.update { it.copy(appUpdate = it.appUpdate.copy(showDialog = true)) }
            return
        }
        if (currentUpdate.status == UpdateStatus.READY_TO_INSTALL &&
            currentUpdate.downloadedApkPath?.let { File(it).exists() } == true
        ) {
            _uiState.update { it.copy(appUpdate = it.appUpdate.copy(showDialog = true)) }
            return
        }
        if (currentUpdate.status == UpdateStatus.CHECKING) return

        updateCheckJob?.cancel()
        _uiState.update {
            it.copy(
                appUpdate = it.appUpdate.copy(
                    status = UpdateStatus.CHECKING,
                    errorMessage = null
                ),
                statusBannerMessage = if (userInitiated) "Checking for updates..." else it.statusBannerMessage
            )
        }

        updateCheckJob = viewModelScope.launch {
            val result = appUpdateManager.checkForUpdate(
                currentVersion = BuildConfig.VERSION_NAME,
                owner = BuildConfig.GITHUB_OWNER,
                repo = BuildConfig.GITHUB_REPO
            )
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _uiState.update {
                        it.copy(
                            appUpdate = it.appUpdate.copy(
                                status = UpdateStatus.AVAILABLE,
                                availableRelease = result.release,
                                downloadProgressPercent = 0,
                                downloadedBytes = 0L,
                                totalBytes = result.release.apkSizeBytes,
                                downloadedApkPath = null,
                                showDialog = true,
                                errorMessage = null,
                                needsInstallPermission = false
                            ),
                            statusBannerMessage = "Update v${result.release.versionName} available"
                        )
                    }
                }

                is UpdateCheckResult.UpToDate -> {
                    _uiState.update {
                        it.copy(
                            appUpdate = it.appUpdate.copy(
                                status = UpdateStatus.UP_TO_DATE,
                                availableRelease = null,
                                showDialog = false,
                                errorMessage = null
                            ),
                            statusBannerMessage = if (userInitiated) {
                                "E-ShoeS is up to date (v${BuildConfig.VERSION_NAME})"
                            } else {
                                it.statusBannerMessage
                            }
                        )
                    }
                }

                UpdateCheckResult.NoReleasePublished -> {
                    _uiState.update {
                        it.copy(
                            appUpdate = it.appUpdate.copy(
                                status = UpdateStatus.UP_TO_DATE,
                                availableRelease = null,
                                showDialog = false,
                                errorMessage = null
                            ),
                            statusBannerMessage = if (userInitiated) {
                                "You're on the latest version (v${BuildConfig.VERSION_NAME})"
                            } else {
                                it.statusBannerMessage
                            }
                        )
                    }
                }

                is UpdateCheckResult.Error -> {
                    _uiState.update {
                        it.copy(
                            appUpdate = it.appUpdate.copy(
                                status = if (userInitiated) UpdateStatus.ERROR else UpdateStatus.IDLE,
                                errorMessage = result.message,
                                showDialog = false
                            ),
                            statusBannerMessage = if (userInitiated) result.message else it.statusBannerMessage
                        )
                    }
                }
            }
        }
    }

    fun startUpdateDownload() {
        val release = _uiState.value.appUpdate.availableRelease ?: return
        if (_uiState.value.appUpdate.status == UpdateStatus.DOWNLOADING) return

        updateDownloadJob?.cancel()
        _uiState.update {
            it.copy(
                appUpdate = it.appUpdate.copy(
                    status = UpdateStatus.DOWNLOADING,
                    downloadProgressPercent = 0,
                    downloadedBytes = 0L,
                    totalBytes = release.apkSizeBytes,
                    downloadedApkPath = null,
                    errorMessage = null,
                    needsInstallPermission = false,
                    showDialog = true
                )
            )
        }

        updateDownloadJob = viewModelScope.launch {
            try {
                val downloadResult = appUpdateManager.downloadApk(
                    release = release,
                    currentVersion = BuildConfig.VERSION_NAME
                ) { downloaded, total, percent ->
                    _uiState.update { state ->
                        state.copy(
                            appUpdate = state.appUpdate.copy(
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                downloadProgressPercent = percent
                            )
                        )
                    }
                }

                downloadResult.fold(
                    onSuccess = { apkFile ->
                        _uiState.update { state ->
                            state.copy(
                                appUpdate = state.appUpdate.copy(
                                    status = UpdateStatus.READY_TO_INSTALL,
                                    downloadProgressPercent = 100,
                                    downloadedApkPath = apkFile.absolutePath,
                                    errorMessage = null,
                                    showDialog = true
                                )
                            )
                        }
                        requestInstallDownloadedUpdate()
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        _uiState.update { state ->
                            state.copy(
                                appUpdate = state.appUpdate.copy(
                                    status = UpdateStatus.ERROR,
                                    errorMessage = error.message ?: "Unable to download update",
                                    showDialog = true
                                )
                            )
                        }
                    }
                )
            } catch (_: CancellationException) {
                _uiState.update { state ->
                    state.copy(
                        appUpdate = state.appUpdate.copy(
                            status = UpdateStatus.AVAILABLE,
                            downloadProgressPercent = 0,
                            downloadedBytes = 0L,
                            errorMessage = null
                        )
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _uiState.update { state ->
            state.copy(
                appUpdate = state.appUpdate.copy(
                    status = if (state.appUpdate.availableRelease != null) {
                        UpdateStatus.AVAILABLE
                    } else {
                        UpdateStatus.IDLE
                    },
                    downloadProgressPercent = 0,
                    downloadedBytes = 0L,
                    showDialog = false
                )
            )
        }
    }

    fun dismissUpdateDialog() {
        _uiState.update { state ->
            state.copy(appUpdate = state.appUpdate.copy(showDialog = false))
        }
    }

    fun requestInstallDownloadedUpdate() {
        val path = _uiState.value.appUpdate.downloadedApkPath
        val apkFile = path?.let { File(it) }
        if (apkFile == null || !apkFile.exists()) {
            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(
                        status = UpdateStatus.AVAILABLE,
                        downloadedApkPath = null,
                        errorMessage = "Update package expired — please download again",
                        showDialog = true
                    )
                )
            }
            return
        }

        val app = getApplication<Application>()
        if (!appUpdateManager.canRequestPackageInstalls()) {
            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(
                        needsInstallPermission = true,
                        showDialog = true
                    ),
                    statusBannerMessage = "Allow app updates in Settings, then return here"
                )
            }
            try {
                app.startActivity(appUpdateManager.buildUnknownSourcesSettingsIntent())
            } catch (_: ActivityNotFoundException) {
                _uiState.update { state ->
                    state.copy(
                        appUpdate = state.appUpdate.copy(
                            status = UpdateStatus.ERROR,
                            errorMessage = "Please enable Install unknown apps in Android Settings"
                        )
                    )
                }
            }
            return
        }

        _uiState.update { state ->
            state.copy(
                appUpdate = state.appUpdate.copy(needsInstallPermission = false)
            )
        }
        try {
            app.startActivity(appUpdateManager.buildInstallApkIntent(apkFile))
        } catch (e: Exception) {
            _uiState.update { state ->
                state.copy(
                    appUpdate = state.appUpdate.copy(
                        status = UpdateStatus.ERROR,
                        errorMessage = e.message ?: "Unable to launch Android installer",
                        showDialog = true
                    )
                )
            }
        }
    }

    fun onAppResumed() {
        val update = _uiState.value.appUpdate
        if (update.needsInstallPermission &&
            update.status == UpdateStatus.READY_TO_INSTALL &&
            appUpdateManager.canRequestPackageInstalls()
        ) {
            requestInstallDownloadedUpdate()
        }
    }

    private fun activateSosInternal(sendToHardware: Boolean) {
        val now = System.currentTimeMillis()
        val current = _uiState.value
        val anchorPoint = current.latestFilteredPoint ?: GpsPoint(
            latitude = UrbanNoiseSimulator.DEFAULT_LAT,
            longitude = UrbanNoiseSimulator.DEFAULT_LON,
            accuracyMeters = 4.0f,
            timestampMs = now
        )

        val contacts = current.emergencyContacts
        val dispatchLog = if (contacts.isNotEmpty()) {
            val names = contacts.joinToString(", ") { it.name }
            "Emergency alert & location sent to Emergency Contacts ($names)"
        } else {
            "Emergency alert & location saved (No emergency contacts added)"
        }

        val sosState = SosAlertState(
            isActive = true,
            triggeredAtMs = now,
            latitude = anchorPoint.latitude,
            longitude = anchorPoint.longitude,
            dispatchLog = dispatchLog,
            notifiedContacts = contacts
        )

        val effectiveLight = resolveEffectiveShoeLightMode(
            selectedMode = current.selectedShoeLightMode,
            sosActive = true
        )

        _uiState.update {
            it.copy(
                effectiveActivity = ActivityState.SOS,
                pollingIntervalSeconds = ActivityState.SOS.pollingIntervalSeconds,
                estimatedBatterySavedPercent = ActivityState.SOS.batterySavedPercent,
                effectiveShoeLightMode = effectiveLight,
                sosState = sosState,
                statusBannerMessage = "Emergency SOS active — live location sharing on"
            )
        }

        if (sendToHardware) {
            bleShoeManager.sendSosCommand(active = true)
        }

        applyAdaptivePollingConfig(ActivityState.SOS)
        startIndoorFallbackLoopIfNeeded()
    }

    private fun cancelSosInternal(
        sendToHardware: Boolean,
        hardwareLightMode: ShoeLightMode?
    ) {
        val current = _uiState.value
        val restoredDetected = activityClassifier.currentState
        val restoredEffective = resolveEffectiveActivityState(
            detectedActivity = restoredDetected,
            sosActive = false
        )

        val nextSelectedLight = when {
            hardwareLightMode != null && hardwareLightMode != ShoeLightMode.SOS_FLASH ->
                hardwareLightMode
            hardwareLightMode == ShoeLightMode.SOS_FLASH -> ShoeLightMode.OFF
            current.selectedShoeLightMode == ShoeLightMode.SOS_FLASH -> ShoeLightMode.OFF
            else -> current.selectedShoeLightMode
        }
        val restoredLight = resolveEffectiveShoeLightMode(
            selectedMode = nextSelectedLight,
            sosActive = false
        )

        _uiState.update {
            it.copy(
                sosState = SosAlertState(),
                detectedActivity = restoredDetected,
                effectiveActivity = restoredEffective,
                pollingIntervalSeconds = restoredEffective.pollingIntervalSeconds,
                estimatedBatterySavedPercent = restoredEffective.batterySavedPercent,
                selectedShoeLightMode = nextSelectedLight,
                effectiveShoeLightMode = restoredLight,
                statusBannerMessage = "SOS cancelled — returned to ${restoredEffective.modeName}"
            )
        }

        if (sendToHardware) {
            bleShoeManager.sendSosCommand(active = false)
            if (nextSelectedLight != ShoeLightMode.OFF) {
                bleShoeManager.sendLightMode(nextSelectedLight)
            }
        }

        applyAdaptivePollingConfig(restoredEffective)
        startIndoorFallbackLoopIfNeeded()
    }

    private fun onHardwareStatePacket(packet: BleShoeStatePacket) {
        val current = _uiState.value

        _uiState.update { state ->
            state.copy(shoeBatteryPercent = packet.batteryPercent)
        }

        when {
            packet.sosActive && !current.sosState.isActive -> {
                activateSosInternal(sendToHardware = false)
            }

            !packet.sosActive && current.sosState.isActive -> {
                cancelSosInternal(
                    sendToHardware = false,
                    hardwareLightMode = packet.lightMode
                )
            }

            !packet.sosActive -> {
                val syncedMode = if (packet.lightMode == ShoeLightMode.SOS_FLASH) {
                    ShoeLightMode.OFF
                } else {
                    packet.lightMode
                }
                _uiState.update { state ->
                    state.copy(
                        shoeBatteryPercent = packet.batteryPercent,
                        selectedShoeLightMode = syncedMode,
                        effectiveShoeLightMode = resolveEffectiveShoeLightMode(
                            selectedMode = syncedMode,
                            sosActive = false
                        )
                    )
                }
            }
        }
    }

    private fun observeBleTelemetry() {
        viewModelScope.launch {
            bleShoeManager.telemetry.collect { ble ->
                val incomingMessage = ble.statusMessage
                val shouldShowBanner =
                    incomingMessage != null && ble.statusEventId != lastObservedBleStatusEventId
                if (ble.statusEventId != 0L) {
                    lastObservedBleStatusEventId = ble.statusEventId
                }

                _uiState.update { current ->
                    current.copy(
                        bleState = ble.connectionState,
                        bleDeviceName = ble.deviceName,
                        shoeBatteryPercent = ble.batteryPercent,
                        effectiveShoeLightMode = resolveEffectiveShoeLightMode(
                            selectedMode = current.selectedShoeLightMode,
                            sosActive = current.sosState.isActive
                        ),
                        statusBannerMessage = if (shouldShowBanner) {
                            incomingMessage
                        } else {
                            current.statusBannerMessage
                        }
                    )
                }
            }
        }
    }

    private fun startAccelerometerMonitoring() {
        sensorLocationManager.startAccelerometer { x, y, z ->
            val (detected, _) = activityClassifier.onAccelerometerSample(x, y, z)
            val now = System.currentTimeMillis()
            val current = _uiState.value

            val stateChanged = detected != current.detectedActivity
            val throttleElapsed = (now - lastAccelUiEmitMs) >= ACCEL_UI_THROTTLE_MS
            if (!stateChanged && !throttleElapsed) return@startAccelerometer
            lastAccelUiEmitMs = now

            val newEffective = resolveEffectiveActivityState(
                detectedActivity = detected,
                sosActive = current.sosState.isActive
            )
            val effectiveChanged = newEffective != current.effectiveActivity

            _uiState.update { state ->
                state.copy(
                    detectedActivity = detected,
                    effectiveActivity = newEffective,
                    pollingIntervalSeconds = newEffective.pollingIntervalSeconds,
                    estimatedBatterySavedPercent = newEffective.batterySavedPercent
                )
            }

            if (effectiveChanged) {
                applyAdaptivePollingConfig(newEffective)
                startIndoorFallbackLoopIfNeeded()
            }
        }
    }

    private fun startLiveLocationUpdates(activityState: ActivityState): Boolean {
        return sensorLocationManager.startLocationUpdates(activityState) { rawPoint ->
            onRealGpsFix(rawPoint)
        }
    }

    private fun onRealGpsFix(rawPoint: GpsPoint) {
        val isFirstRealFix = !hasReceivedRealGpsFix
        hasReceivedRealGpsFix = true

        // Stop indoor fallback loop immediately once a real GPS fix arrives
        indoorFallbackJob?.cancel()
        indoorFallbackJob = null

        // Reset Kalman anchor and clear indoor fallback track on first real GPS fix
        // so the default anchor does not reject real fixes elsewhere as outliers.
        if (isFirstRealFix) {
            gpsNoiseFilter.reset()
            _uiState.update {
                it.copy(
                    filteredTrack = emptyList(),
                    latestFilteredPoint = null
                )
            }
        }

        val filteredResult = gpsNoiseFilter.process(rawPoint)
        applyFilteredGpsResult(
            result = filteredResult,
            isUsingSimulatedLocation = false
        )
    }

    /**
     * Streams clean indoor fallback coordinates (injectUrbanNoise = false) whenever no real GPS fix
     * is available or location permission is denied. Stops automatically when a real GPS fix arrives.
     */
    private fun startIndoorFallbackLoopIfNeeded() {
        indoorFallbackJob?.cancel()
        indoorFallbackJob = null

        val shouldRunFallback = !hasReceivedRealGpsFix || !_uiState.value.locationPermissionGranted
        if (!shouldRunFallback) return

        indoorFallbackJob = viewModelScope.launch {
            while (isActive && (!hasReceivedRealGpsFix || !_uiState.value.locationPermissionGranted)) {
                val activeActivity = _uiState.value.effectiveActivity
                val stepMs = indoorFallbackCadenceMsFor(activeActivity)
                delay(stepMs)

                if (!isActive || (hasReceivedRealGpsFix && _uiState.value.locationPermissionGranted)) {
                    break
                }

                val currentActivity = _uiState.value.effectiveActivity
                val sample = urbanNoiseSimulator.nextSample(
                    activityState = currentActivity,
                    dtSeconds = stepMs / 1000.0,
                    timestampMs = System.currentTimeMillis(),
                    injectUrbanNoise = false
                )
                val result = gpsNoiseFilter.process(sample.rawPoint)
                applyFilteredGpsResult(
                    result = result,
                    isUsingSimulatedLocation = true
                )
            }
        }
    }

    private fun applyFilteredGpsResult(
        result: FilteredGpsResult,
        isUsingSimulatedLocation: Boolean
    ) {
        _uiState.update { current ->
            val updatedFilteredTrack = (current.filteredTrack + result.filteredPoint).takeLast(MAX_TRACK_POINTS)

            val updatedSos = if (current.sosState.isActive) {
                current.sosState.copy(
                    latitude = result.filteredPoint.latitude,
                    longitude = result.filteredPoint.longitude
                )
            } else {
                current.sosState
            }

            current.copy(
                isUsingSimulatedLocation = isUsingSimulatedLocation,
                filteredTrack = updatedFilteredTrack,
                latestFilteredPoint = result.filteredPoint,
                lastFixTimestampMs = result.filteredPoint.timestampMs,
                totalUpdatesCount = current.totalUpdatesCount + 1,
                sosState = updatedSos
            )
        }
    }

    private fun applyAdaptivePollingConfig(activityState: ActivityState) {
        sensorLocationManager.updatePollingConfig(activityState)
    }

    private fun indoorFallbackCadenceMsFor(activityState: ActivityState): Long =
        activityState.pollingIntervalSeconds * 1_000L

    override fun onCleared() {
        indoorFallbackJob?.cancel()
        updateCheckJob?.cancel()
        updateDownloadJob?.cancel()
        sensorLocationManager.stop()
        bleShoeManager.stop()
        super.onCleared()
    }

    companion object {
        private const val MAX_TRACK_POINTS = 300
        private const val ACCEL_UI_THROTTLE_MS = 250L
        private const val AUTO_UPDATE_STARTUP_DELAY_MS = 1_200L
    }
}
