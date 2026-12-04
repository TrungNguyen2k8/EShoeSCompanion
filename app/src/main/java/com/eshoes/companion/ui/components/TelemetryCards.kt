package com.eshoes.companion.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eshoes.companion.model.ActivityState
import com.eshoes.companion.ui.theme.AmberPulse
import com.eshoes.companion.ui.theme.CrimsonRed
import com.eshoes.companion.ui.theme.ElectricCyan
import com.eshoes.companion.ui.theme.NeonGreen
import com.eshoes.companion.ui.theme.ObsidianBg
import com.eshoes.companion.ui.theme.SurfaceCard
import com.eshoes.companion.ui.theme.SurfaceCardBorder
import com.eshoes.companion.ui.theme.TextPrimary
import com.eshoes.companion.ui.theme.TextSecondary

@Composable
fun TelemetryCards(
    effectiveActivity: ActivityState,
    pollingIntervalSeconds: Int,
    estimatedBatterySavedPercent: Int,
    modifier: Modifier = Modifier
) {
    SmartGpsCard(
        effectiveActivity = effectiveActivity,
        pollingIntervalSeconds = pollingIntervalSeconds,
        estimatedBatterySavedPercent = estimatedBatterySavedPercent,
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun SmartGpsCard(
    effectiveActivity: ActivityState,
    pollingIntervalSeconds: Int,
    estimatedBatterySavedPercent: Int,
    modifier: Modifier = Modifier
) {
    val accentColor by animateColorAsState(
        targetValue = when (effectiveActivity) {
            ActivityState.STATIONARY -> NeonGreen
            ActivityState.WALKING -> ElectricCyan
            ActivityState.RUNNING -> AmberPulse
            ActivityState.SOS -> CrimsonRed
        },
        label = "gpsCardAccent"
    )

    val batteryFraction by animateFloatAsState(
        targetValue = (estimatedBatterySavedPercent / 100f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 400),
        label = "batteryFraction"
    )

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = SurfaceCard,
        border = BorderStroke(
            width = 1.dp,
            color = if (effectiveActivity == ActivityState.SOS) {
                CrimsonRed.copy(alpha = 0.65f)
            } else {
                SurfaceCardBorder
            }
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(accentColor, accentColor.copy(alpha = 0.25f))
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GpsFixed,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "SMART GPS",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp
                        )
                    }

                    Text(
                        text = effectiveActivity.modeName,
                        color = accentColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "${pollingIntervalSeconds}s",
                            color = accentColor,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 24.sp
                        )
                        Column {
                            Text(
                                text = effectiveActivity.displayName,
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Adaptive location updates",
                                color = TextSecondary,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(0.85f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Battery Saved",
                                color = TextSecondary,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "$estimatedBatterySavedPercent%",
                                color = if (estimatedBatterySavedPercent > 0) NeonGreen else CrimsonRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(ObsidianBg)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(batteryFraction)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        Brush.horizontalGradient(
                                            colors = listOf(
                                                accentColor.copy(alpha = 0.75f),
                                                accentColor
                                            )
                                        )
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}
