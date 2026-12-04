package com.eshoes.companion.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eshoes.companion.model.ShoeLightMode
import com.eshoes.companion.ui.theme.AmberPulse
import com.eshoes.companion.ui.theme.CrimsonRed
import com.eshoes.companion.ui.theme.ElectricCyan
import com.eshoes.companion.ui.theme.NeonGreen
import com.eshoes.companion.ui.theme.ObsidianBg
import com.eshoes.companion.ui.theme.SurfaceCard
import com.eshoes.companion.ui.theme.SurfaceCardBorder
import com.eshoes.companion.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShoeLightStatusTab(
    activeMode: ShoeLightMode,
    isSosActive: Boolean,
    onSelectMode: (ShoeLightMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeAccent by animateColorAsState(
        targetValue = accentColorForLightMode(activeMode),
        label = "shoeLightAccent"
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = SurfaceCard,
        border = BorderStroke(
            width = 1.dp,
            color = if (activeMode == ShoeLightMode.SOS_FLASH) {
                CrimsonRed.copy(alpha = 0.7f)
            } else {
                SurfaceCardBorder
            }
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(
                        if (activeMode == ShoeLightMode.RGB_360) {
                            Brush.horizontalGradient(
                                colors = listOf(ElectricCyan, NeonGreen, AmberPulse, Color(0xFFE040FB))
                            )
                        } else {
                            Brush.horizontalGradient(
                                colors = listOf(activeAccent, activeAccent.copy(alpha = 0.25f))
                            )
                        }
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                // Header Row: SHOE LIGHT + Active State Pill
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
                            imageVector = Icons.Rounded.Lightbulb,
                            contentDescription = "Shoe Light",
                            tint = activeAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "SHOE LIGHT",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(activeAccent.copy(alpha = 0.16f))
                            .border(
                                width = 1.dp,
                                color = activeAccent.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(50)
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = activeMode.label,
                            color = activeAccent,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // Selectable Light Mode Tabs (SOS Flash is reserved for the 3s Emergency SOS hold)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShoeLightMode.entries
                        .filter { it != ShoeLightMode.SOS_FLASH }
                        .forEach { mode ->
                        val isSelected = mode == activeMode
                        val chipColor = accentColorForLightMode(mode)
                        val bgColor by animateColorAsState(
                            targetValue = if (isSelected) {
                                chipColor.copy(alpha = 0.22f)
                            } else {
                                ObsidianBg.copy(alpha = 0.65f)
                            },
                            label = "lightTabBg_${mode.name}"
                        )
                        val borderColor by animateColorAsState(
                            targetValue = if (isSelected) chipColor else SurfaceCardBorder,
                            label = "lightTabBorder_${mode.name}"
                        )

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(bgColor)
                                .border(
                                    width = if (isSelected) 1.3.dp else 1.dp,
                                    color = borderColor,
                                    shape = RoundedCornerShape(9.dp)
                                )
                                .clickable(enabled = !isSosActive) { onSelectMode(mode) }
                                .padding(horizontal = 9.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                color = if (isSelected) chipColor else TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun accentColorForLightMode(mode: ShoeLightMode): Color = when (mode) {
    ShoeLightMode.OFF -> TextSecondary
    ShoeLightMode.FRONT_LIGHT -> ElectricCyan
    ShoeLightMode.RGB_360 -> Color(0xFFE040FB)
    ShoeLightMode.NIGHT_FLASH -> AmberPulse
    ShoeLightMode.SOS_FLASH -> CrimsonRed
}
