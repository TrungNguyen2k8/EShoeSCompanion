package com.eshoes.companion.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.model.BleConnectionState
import com.eshoes.companion.model.EShoeSUiState
import com.eshoes.companion.model.EmergencyContact
import com.eshoes.companion.model.GpsPoint
import com.eshoes.companion.model.ShoeLightMode
import com.eshoes.companion.model.SosAlertState
import com.eshoes.companion.ui.components.EmergencyContactsSheet
import com.eshoes.companion.ui.components.HoldToSosButton
import com.eshoes.companion.ui.components.OsmTrackMap
import com.eshoes.companion.ui.components.ShoeLightStatusTab
import com.eshoes.companion.ui.components.SosAlertBanner
import com.eshoes.companion.ui.components.SosAlertDialog
import com.eshoes.companion.ui.components.TelemetryCards
import com.eshoes.companion.ui.components.TopStatusBar
import com.eshoes.companion.ui.components.UpdateDialog
import com.eshoes.companion.ui.theme.EShoeSTheme
import com.eshoes.companion.ui.theme.ElectricCyan
import com.eshoes.companion.ui.theme.ObsidianBg
import com.eshoes.companion.ui.theme.SurfaceDark
import com.eshoes.companion.ui.theme.TextPrimary
import com.eshoes.companion.ui.theme.TextSecondary
import com.eshoes.companion.viewmodel.EShoeSViewModel
import kotlinx.coroutines.delay

@Composable
fun EShoeSDashboardScreen(
    viewModel: EShoeSViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    EShoeSDashboardContent(
        uiState = uiState,
        onToggleBle = viewModel::toggleBleConnection,
        onSelectShoeLightMode = viewModel::selectShoeLightMode,
        onTriggerSos = viewModel::triggerShoeSos,
        onCancelSos = viewModel::cancelSos,
        onClearTracks = viewModel::clearTracks,
        onSetContactsSheetVisible = viewModel::setContactsSheetVisible,
        onAddEmergencyContact = viewModel::addEmergencyContact,
        onRemoveEmergencyContact = viewModel::removeEmergencyContact,
        onDismissStatusBanner = viewModel::dismissStatusBanner,
        onCheckForUpdates = { viewModel.checkForAppUpdates(userInitiated = true) },
        onDownloadUpdate = viewModel::startUpdateDownload,
        onInstallUpdate = viewModel::requestInstallDownloadedUpdate,
        onCancelUpdateDownload = viewModel::cancelUpdateDownload,
        onDismissUpdateDialog = viewModel::dismissUpdateDialog,
        modifier = modifier
    )
}

@Composable
fun EShoeSDashboardContent(
    uiState: EShoeSUiState,
    onToggleBle: () -> Unit,
    onSelectShoeLightMode: (ShoeLightMode) -> Unit,
    onTriggerSos: () -> Unit,
    onCancelSos: () -> Unit,
    onClearTracks: () -> Unit,
    onSetContactsSheetVisible: (Boolean) -> Unit,
    onAddEmergencyContact: (String, String) -> Unit,
    onRemoveEmergencyContact: (String) -> Unit,
    onDismissStatusBanner: () -> Unit,
    onCheckForUpdates: () -> Unit = {},
    onDownloadUpdate: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onDismissUpdateDialog: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var isSosDialogDismissed by rememberSaveable { mutableStateOf(false) }

    // Automatically open the SOS alert dialog whenever SOS triggers
    LaunchedEffect(uiState.sosState.isActive, uiState.sosState.triggeredAtMs) {
        if (uiState.sosState.isActive) {
            isSosDialogDismissed = false
        }
    }

    // Auto-dismiss transient status toast after a short interval
    LaunchedEffect(uiState.statusBannerMessage) {
        if (uiState.statusBannerMessage != null) {
            delay(3500L)
            onDismissStatusBanner()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Top Status Bar
            TopStatusBar(
                bleState = uiState.bleState,
                bleDeviceName = uiState.bleDeviceName,
                shoeBatteryPercent = uiState.shoeBatteryPercent,
                effectiveActivity = uiState.effectiveActivity,
                pollingIntervalSeconds = uiState.pollingIntervalSeconds,
                estimatedBatterySavedPercent = uiState.estimatedBatterySavedPercent,
                isSosActive = uiState.sosState.isActive,
                emergencyContactsCount = uiState.emergencyContacts.size,
                updateStatus = uiState.appUpdate.status,
                onToggleBle = onToggleBle,
                onOpenContacts = { onSetContactsSheetVisible(true) },
                onCheckForUpdates = onCheckForUpdates,
                modifier = Modifier
                    .background(SurfaceDark)
                    .statusBarsPadding()
            )

            // Main Dashboard Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 2. Conditional High-Priority SOS Alert Banner
                AnimatedVisibility(
                    visible = uiState.sosState.isActive,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    SosAlertBanner(
                        sosState = uiState.sosState,
                        onShowDetails = { isSosDialogDismissed = false },
                        onCancelSos = onCancelSos
                    )
                }

                // 3. Center Interactive OSMDroid Track Map
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    OsmTrackMap(
                        filteredTrack = uiState.filteredTrack,
                        latestFilteredPoint = uiState.latestFilteredPoint,
                        isUsingSimulatedLocation = uiState.isUsingSimulatedLocation,
                        isSosActive = uiState.sosState.isActive,
                        onClearTracks = onClearTracks,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Floating transient status toast over bottom-left of map
                    androidx.compose.animation.AnimatedVisibility(
                        visible = uiState.statusBannerMessage != null,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 10.dp, bottom = 10.dp, end = 108.dp)
                    ) {
                        StatusToastPill(
                            message = uiState.statusBannerMessage.orEmpty(),
                            onDismiss = onDismissStatusBanner
                        )
                    }
                }

                // 4. Smart GPS Activity & Battery Telemetry Card
                TelemetryCards(
                    effectiveActivity = uiState.effectiveActivity,
                    pollingIntervalSeconds = uiState.pollingIntervalSeconds,
                    estimatedBatterySavedPercent = uiState.estimatedBatterySavedPercent
                )

                // 5. Shoe Light Status Tab
                ShoeLightStatusTab(
                    activeMode = uiState.effectiveShoeLightMode,
                    isSosActive = uiState.sosState.isActive,
                    onSelectMode = onSelectShoeLightMode
                )

                // 6. 3.0s Emergency SOS Control
                HoldToSosButton(
                    isSosActive = uiState.sosState.isActive,
                    onTriggerSos = onTriggerSos,
                    onCancelSos = onCancelSos
                )
            }
        }
    }

    // High-Priority SOS Alert Modal Dialog
    if (uiState.sosState.isActive && !isSosDialogDismissed) {
        SosAlertDialog(
            sosState = uiState.sosState,
            onDismissDialog = { isSosDialogDismissed = true },
            onCancelSos = onCancelSos
        )
    }

    // Emergency Contacts Bottom Sheet
    if (uiState.showContactsSheet) {
        EmergencyContactsSheet(
            contacts = uiState.emergencyContacts,
            onAddContact = onAddEmergencyContact,
            onRemoveContact = onRemoveEmergencyContact,
            onDismiss = { onSetContactsSheetVisible(false) }
        )
    }

    // In-App GitHub Release Update Dialog
    if (uiState.appUpdate.showDialog) {
        UpdateDialog(
            updateState = uiState.appUpdate,
            onDownloadAndInstall = onDownloadUpdate,
            onInstallReadyApk = onInstallUpdate,
            onCancelDownload = onCancelUpdateDownload,
            onDismiss = onDismissUpdateDialog
        )
    }
}

@Composable
private fun StatusToastPill(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onDismiss),
        shape = RoundedCornerShape(10.dp),
        color = ObsidianBg.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = message,
                color = TextPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Dismiss status",
                tint = TextSecondary,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun EShoeSDashboardPreview() {
    EShoeSTheme {
        EShoeSDashboardContent(
            uiState = EShoeSUiState(
                bleState = BleConnectionState.CONNECTED,
                bleDeviceName = "E-ShoeS",
                shoeBatteryPercent = 88,
                detectedActivity = ActivityState.WALKING,
                effectiveActivity = ActivityState.WALKING,
                pollingIntervalSeconds = 5,
                estimatedBatterySavedPercent = 80,
                isUsingSimulatedLocation = false,
                latestFilteredPoint = GpsPoint(37.427512, -122.169734),
                selectedShoeLightMode = ShoeLightMode.FRONT_LIGHT,
                effectiveShoeLightMode = ShoeLightMode.FRONT_LIGHT,
                emergencyContacts = listOf(
                    EmergencyContact("1", "Mom", "+1 (555) 010-2048"),
                    EmergencyContact("2", "Emergency Contact 1", "+1 (555) 019-9110")
                )
            ),
            onToggleBle = {},
            onSelectShoeLightMode = {},
            onTriggerSos = {},
            onCancelSos = {},
            onClearTracks = {},
            onSetContactsSheetVisible = {},
            onAddEmergencyContact = { _, _ -> },
            onRemoveEmergencyContact = {},
            onDismissStatusBanner = {}
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 780)
@Composable
private fun EShoeSDashboardSosCompactPreview() {
    EShoeSTheme {
        EShoeSDashboardContent(
            uiState = EShoeSUiState(
                bleState = BleConnectionState.CONNECTED,
                bleDeviceName = "E-ShoeS",
                shoeBatteryPercent = 88,
                detectedActivity = ActivityState.WALKING,
                effectiveActivity = ActivityState.SOS,
                pollingIntervalSeconds = 1,
                estimatedBatterySavedPercent = 0,
                isUsingSimulatedLocation = true,
                latestFilteredPoint = GpsPoint(37.427512, -122.169734),
                selectedShoeLightMode = ShoeLightMode.FRONT_LIGHT,
                effectiveShoeLightMode = ShoeLightMode.SOS_FLASH,
                sosState = SosAlertState(
                    isActive = true,
                    triggeredAtMs = 1_700_000_000_000L,
                    latitude = 37.427512,
                    longitude = -122.169734
                ),
                emergencyContacts = listOf(
                    EmergencyContact("1", "Mom", "+1 (555) 010-2048")
                )
            ),
            onToggleBle = {},
            onSelectShoeLightMode = {},
            onTriggerSos = {},
            onCancelSos = {},
            onClearTracks = {},
            onSetContactsSheetVisible = {},
            onAddEmergencyContact = { _, _ -> },
            onRemoveEmergencyContact = {},
            onDismissStatusBanner = {}
        )
    }
}
