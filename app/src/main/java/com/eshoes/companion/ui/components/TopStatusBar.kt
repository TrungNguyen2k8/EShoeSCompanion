package com.eshoes.companion.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.model.BleConnectionState
import com.eshoes.companion.model.UpdateStatus
import com.eshoes.companion.ui.theme.AmberPulse
import com.eshoes.companion.ui.theme.CrimsonRed
import com.eshoes.companion.ui.theme.ElectricCyan
import com.eshoes.companion.ui.theme.NeonGreen
import com.eshoes.companion.ui.theme.ObsidianBg
import com.eshoes.companion.ui.theme.SurfaceCard
import com.eshoes.companion.ui.theme.SurfaceCardBorder
import com.eshoes.companion.ui.theme.SurfaceDark
import com.eshoes.companion.ui.theme.TextPrimary
import com.eshoes.companion.ui.theme.TextSecondary

@Composable
fun TopStatusBar(
    bleState: BleConnectionState,
    bleDeviceName: String,
    shoeBatteryPercent: Int,
    effectiveActivity: ActivityState,
    pollingIntervalSeconds: Int,
    estimatedBatterySavedPercent: Int,
    isSosActive: Boolean,
    emergencyContactsCount: Int,
    updateStatus: UpdateStatus = UpdateStatus.IDLE,
    onToggleBle: () -> Unit,
    onOpenContacts: () -> Unit,
    onCheckForUpdates: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "topBarPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val bleAccent by animateColorAsState(
        targetValue = when (bleState) {
            BleConnectionState.CONNECTED -> NeonGreen
            BleConnectionState.CONNECTING -> AmberPulse
            BleConnectionState.DISCONNECTED -> CrimsonRed
        },
        label = "bleAccent"
    )

    val bleIcon = when (bleState) {
        BleConnectionState.CONNECTED -> Icons.Rounded.BluetoothConnected
        BleConnectionState.CONNECTING -> Icons.AutoMirrored.Rounded.BluetoothSearching
        BleConnectionState.DISCONNECTED -> Icons.Rounded.BluetoothDisabled
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = SurfaceDark,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                // Row 1: Brand + BLE Pill + Contacts Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Brand Mark
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = if (isSosActive) {
                                            listOf(CrimsonRed, Color(0xFFB71C1C))
                                        } else {
                                            listOf(NeonGreen, ElectricCyan)
                                        }
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = "E-ShoeS",
                                tint = ObsidianBg,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.Center) {
                            Text(
                                text = "E-ShoeS",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.4.sp,
                                maxLines = 1
                            )
                            Text(
                                text = "COMPANION",
                                color = if (isSosActive) CrimsonRed else ElectricCyan,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.1.sp,
                                maxLines = 1
                            )
                        }
                    }

                    // Clickable BLE Status Pill
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onToggleBle),
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceCard,
                        border = BorderStroke(1.dp, bleAccent.copy(alpha = 0.42f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .alpha(
                                        if (bleState == BleConnectionState.CONNECTING) pulseAlpha else 1f
                                    )
                                    .clip(CircleShape)
                                    .background(bleAccent)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = bleState.label,
                                    color = TextPrimary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = when (bleState) {
                                    BleConnectionState.CONNECTED ->
                                        "Battery $shoeBatteryPercent%"
                                    BleConnectionState.CONNECTING ->
                                        "Searching for $bleDeviceName..."
                                    BleConnectionState.DISCONNECTED ->
                                        "Tap to connect $bleDeviceName"
                                }
                                Text(
                                    text = subtitle,
                                    color = if (bleState == BleConnectionState.CONNECTED) {
                                        bleAccent
                                    } else {
                                        TextSecondary
                                    },
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = bleIcon,
                                contentDescription = "Toggle Bluetooth connection",
                                tint = bleAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    // App Update Icon Button with Availability Dot
                    val hasPendingUpdate = updateStatus == UpdateStatus.AVAILABLE ||
                        updateStatus == UpdateStatus.READY_TO_INSTALL
                    val isBusyUpdating = updateStatus == UpdateStatus.CHECKING ||
                        updateStatus == UpdateStatus.DOWNLOADING
                    Box(contentAlignment = Alignment.TopEnd) {
                        Surface(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .clickable(onClick = onCheckForUpdates),
                            shape = RoundedCornerShape(11.dp),
                            color = SurfaceCard,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    hasPendingUpdate -> NeonGreen.copy(alpha = 0.7f)
                                    isBusyUpdating -> ElectricCyan.copy(alpha = 0.6f)
                                    else -> SurfaceCardBorder
                                }
                            )
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = "Check for app updates",
                                    tint = when {
                                        hasPendingUpdate -> NeonGreen
                                        isBusyUpdating -> ElectricCyan
                                        else -> TextSecondary
                                    },
                                    modifier = Modifier
                                        .size(19.dp)
                                        .alpha(if (isBusyUpdating) pulseAlpha else 1f)
                                )
                            }
                        }
                        if (hasPendingUpdate) {
                            Box(
                                modifier = Modifier
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(NeonGreen)
                                    .border(1.5.dp, SurfaceDark, CircleShape)
                            )
                        }
                    }

                    // Emergency Contacts Icon Button with Badge
                    Box(contentAlignment = Alignment.TopEnd) {
                        Surface(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .clickable(onClick = onOpenContacts),
                            shape = RoundedCornerShape(11.dp),
                            color = SurfaceCard,
                            border = BorderStroke(1.dp, SurfaceCardBorder)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Contacts,
                                    contentDescription = "Emergency Contacts",
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .offset(x = 3.dp, y = (-3).dp)
                                .size(17.dp)
                                .clip(CircleShape)
                                .background(
                                    if (emergencyContactsCount > 0) ElectricCyan else CrimsonRed
                                )
                                .border(1.5.dp, SurfaceDark, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = emergencyContactsCount.coerceAtMost(9).toString(),
                                color = ObsidianBg,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                // Row 2: Battery Saver Pill + SOS Status Badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val isEmergencyMode = isSosActive || effectiveActivity == ActivityState.SOS
                    val powerPillAccent = when {
                        isEmergencyMode -> CrimsonRed
                        estimatedBatterySavedPercent >= 80 -> NeonGreen
                        estimatedBatterySavedPercent > 0 -> ElectricCyan
                        else -> AmberPulse
                    }
                    val powerLabel = when {
                        isEmergencyMode -> "EMERGENCY • HIGH ACCURACY (${pollingIntervalSeconds}s)"
                        effectiveActivity == ActivityState.STATIONARY ->
                            "${estimatedBatterySavedPercent}% SAVED • BATTERY SAVER (${pollingIntervalSeconds}s)"
                        else ->
                            "${estimatedBatterySavedPercent}% SAVED • ${effectiveActivity.modeName.uppercase()} (${pollingIntervalSeconds}s)"
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(50))
                            .background(powerPillAccent.copy(alpha = 0.14f))
                            .border(
                                width = 1.dp,
                                color = powerPillAccent.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(50)
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (isEmergencyMode) {
                                Icons.Rounded.Bolt
                            } else {
                                Icons.Rounded.BatteryStd
                            },
                            contentDescription = null,
                            tint = powerPillAccent,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = powerLabel,
                            color = powerPillAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // SOS Status Badge
                    if (isSosActive) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(CrimsonRed.copy(alpha = 0.25f + 0.55f * pulseAlpha))
                                .border(1.dp, CrimsonRed, RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "SOS ACTIVE",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.7.sp
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(SurfaceCard)
                                .border(1.dp, SurfaceCardBorder, RoundedCornerShape(50))
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "STANDBY",
                                color = TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp
                            )
                        }
                    }
                }
            }

            // Bottom hairline divider
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        if (isSosActive) CrimsonRed.copy(alpha = 0.65f) else SurfaceCardBorder
                    )
            )
        }
    }
}
