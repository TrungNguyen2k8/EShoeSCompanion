package com.eshoes.companion.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eshoes.companion.ui.theme.AmberPulse
import com.eshoes.companion.ui.theme.CrimsonRed
import com.eshoes.companion.ui.theme.NeonGreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

internal const val SOS_HOLD_DURATION_MS = 3000L

@Composable
fun HoldToSosButton(
    isSosActive: Boolean,
    onTriggerSos: () -> Unit,
    onCancelSos: () -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val currentIsSosActive by rememberUpdatedState(isSosActive)
    val currentOnTriggerSos by rememberUpdatedState(onTriggerSos)
    val currentOnCancelSos by rememberUpdatedState(onCancelSos)

    var isHolding by remember { mutableStateOf(false) }
    var holdProgress by remember { mutableFloatStateOf(0f) }

    val infiniteTransition = rememberInfiniteTransition(label = "sosButtonPulse")
    val activePulse by infiniteTransition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "activePulse"
    )

    val remainingSeconds = ((1f - holdProgress) * (SOS_HOLD_DURATION_MS / 1000f))
        .coerceAtLeast(0f)

    val buttonShape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(buttonShape)
            .background(
                if (isSosActive) {
                    Brush.horizontalGradient(
                        colors = listOf(
                            CrimsonRed.copy(alpha = activePulse),
                            Color(0xFFC51133).copy(alpha = activePulse)
                        )
                    )
                } else {
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xFF281219),
                            Color(0xFF1F1218)
                        )
                    )
                }
            )
            .border(
                width = if (isHolding || isSosActive) 2.dp else 1.4.dp,
                color = when {
                    isSosActive -> Color.White.copy(alpha = 0.75f)
                    isHolding -> CrimsonRed
                    else -> CrimsonRed.copy(alpha = 0.65f)
                },
                shape = buttonShape
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        val wasSosActiveOnPress = currentIsSosActive
                        if (wasSosActiveOnPress) {
                            val released = tryAwaitRelease()
                            if (released) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnCancelSos()
                            }
                            return@detectTapGestures
                        }

                        isHolding = true
                        holdProgress = 0f
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                        val timerJob = coroutineScope.launch {
                            val startMs = SystemClock.elapsedRealtime()
                            while (true) {
                                val elapsed = SystemClock.elapsedRealtime() - startMs
                                val progress = (elapsed.toFloat() / SOS_HOLD_DURATION_MS.toFloat())
                                    .coerceIn(0f, 1f)
                                holdProgress = progress
                                if (elapsed >= SOS_HOLD_DURATION_MS) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentOnTriggerSos()
                                    break
                                }
                                delay(16L)
                            }
                        }

                        try {
                            tryAwaitRelease()
                        } finally {
                            timerJob.cancel()
                            isHolding = false
                            holdProgress = 0f
                        }
                    }
                )
            }
    ) {
        // Horizontal progress fill bar behind text while holding
        if (!isSosActive && holdProgress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(holdProgress)
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                CrimsonRed.copy(alpha = 0.35f),
                                CrimsonRed.copy(alpha = 0.65f)
                            )
                        )
                    )
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Circular Progress Ring + Icon / Countdown
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isSosActive) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel SOS",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 3.5.dp.toPx()
                        val inset = strokeWidth / 2f
                        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                        val topLeft = Offset(inset, inset)

                        drawArc(
                            color = CrimsonRed.copy(alpha = 0.28f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth)
                        )

                        if (holdProgress > 0f) {
                            drawArc(
                                brush = Brush.sweepGradient(
                                    colors = listOf(CrimsonRed, AmberPulse, NeonGreen, CrimsonRed)
                                ),
                                startAngle = -90f,
                                sweepAngle = 360f * holdProgress,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                        }
                    }

                    if (isHolding) {
                        Text(
                            text = String.format(Locale.US, "%.1f", remainingSeconds),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = "Hold for SOS",
                            tint = CrimsonRed,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Uppercase Headline Only (no subtitle in any state)
            Text(
                text = when {
                    isSosActive -> "CANCEL / RESET SOS"
                    isHolding -> "KEEP HOLDING FOR EMERGENCY SOS..."
                    else -> "HOLD 3s FOR EMERGENCY SOS"
                },
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.45.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            if (isSosActive) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
