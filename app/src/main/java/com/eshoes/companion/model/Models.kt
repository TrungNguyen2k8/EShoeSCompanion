package com.eshoes.companion.model

enum class ActivityState(
    val displayName: String,
    val modeName: String,
    val pollingIntervalSeconds: Int,
    val batterySavedPercent: Int
) {
    STATIONARY("Stationary / Resting", "Battery Saver Mode", 30, 97),
    WALKING("Walking", "Balanced Mode", 5, 80),
    RUNNING("Running", "Active Mode", 2, 50),
    SOS("SOS Emergency", "High-Priority Mode", 1, 0)
}

enum class BleConnectionState(val label: String) {
    CONNECTED("Connected: E-ShoeS"),
    CONNECTING("Connecting: E-ShoeS..."),
    DISCONNECTED("Disconnected: E-ShoeS")
}

enum class ShoeLightMode(val label: String) {
    OFF("Off"),
    FRONT_LIGHT("Front Light"),
    RGB_360("360° RGB"),
    NIGHT_FLASH("Night Flash"),
    SOS_FLASH("SOS Flash")
}

fun resolveEffectiveShoeLightMode(
    selectedMode: ShoeLightMode,
    sosActive: Boolean
): ShoeLightMode = if (sosActive) ShoeLightMode.SOS_FLASH else selectedMode

fun resolveEffectiveActivityState(
    detectedActivity: ActivityState,
    sosActive: Boolean
): ActivityState = if (sosActive) ActivityState.SOS else detectedActivity

data class GpsPoint(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float = 5f,
    val timestampMs: Long = System.currentTimeMillis()
)

data class FilteredGpsResult(
    val rawPoint: GpsPoint,
    val filteredPoint: GpsPoint,
    val isOutlierRejected: Boolean,
    val rawJumpMeters: Double,
    val filteredStepMeters: Double,
    val rawJitterAvgMeters: Double,
    val filteredSmoothnessMeters: Double
)

data class EmergencyContact(
    val id: String,
    val name: String,
    val phoneNumber: String
)

data class SosAlertState(
    val isActive: Boolean = false,
    val triggeredAtMs: Long = 0L,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val dispatchLog: String = "",
    val notifiedContacts: List<EmergencyContact> = emptyList()
)

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val releaseNotes: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
    val publishedAt: String
)

enum class UpdateStatus {
    IDLE,
    CHECKING,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    UP_TO_DATE,
    ERROR
}

data class AppUpdateUiState(
    val currentVersion: String = "1.0.0",
    val status: UpdateStatus = UpdateStatus.IDLE,
    val availableRelease: AppReleaseInfo? = null,
    val downloadProgressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val showDialog: Boolean = false,
    val errorMessage: String? = null,
    val needsInstallPermission: Boolean = false
)

data class EShoeSUiState(
    val bleState: BleConnectionState = BleConnectionState.DISCONNECTED,
    val bleDeviceName: String = "E-ShoeS",
    val shoeBatteryPercent: Int = 88,
    val detectedActivity: ActivityState = ActivityState.STATIONARY,
    val effectiveActivity: ActivityState = ActivityState.STATIONARY,
    val pollingIntervalSeconds: Int = 30,
    val estimatedBatterySavedPercent: Int = 97,
    val isUsingSimulatedLocation: Boolean = true,
    val locationPermissionGranted: Boolean = false,
    val filteredTrack: List<GpsPoint> = emptyList(),
    val latestFilteredPoint: GpsPoint? = null,
    val lastFixTimestampMs: Long = 0L,
    val totalUpdatesCount: Int = 0,
    val selectedShoeLightMode: ShoeLightMode = ShoeLightMode.OFF,
    val effectiveShoeLightMode: ShoeLightMode = ShoeLightMode.OFF,
    val sosState: SosAlertState = SosAlertState(),
    val emergencyContacts: List<EmergencyContact> = emptyList(),
    val showContactsSheet: Boolean = false,
    val statusBannerMessage: String? = null,
    val appUpdate: AppUpdateUiState = AppUpdateUiState()
)
