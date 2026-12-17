package com.steam.academy.lab01.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.steam.academy.lab01.data.RobotStatus
import com.steam.academy.lab01.ui.theme.StatusOk
import com.steam.academy.lab01.ui.theme.StatusWarn
import kotlin.math.roundToInt

/**
 * Guided & Neutral Calibration Wizard matching AMEC_WitMotion.ino's step machine:
 *   step 0 = Neutro
 *   step 1 = Gesto de AVANZAR
 *   step 2 = Gesto de GIRAR MUÑECA
 *   step 3 = Volver a neutro
 */
@Composable
fun CalibrationWizardCard(
    status: RobotStatus,
    modifier: Modifier = Modifier
) {
    val step = status.step
    val guided = status.guided
    var lastGestureStep by remember { mutableIntStateOf(0) }
    if (step == 1 || step == 2) lastGestureStep = step

    val activeStepIdx = if (step == 3) lastGestureStep else step
    val gmin = status.gmin.coerceAtLeast(1.0)
    val holdFrac = (status.holdMs.toFloat() / status.holdNeed.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    val angleFrac = when (step) {
        1, 2 -> (status.relMag / gmin).toFloat().coerceIn(0f, 1f)
        3 -> (1.0 - status.relMag / gmin).toFloat().coerceIn(0f, 1f)
        else -> holdFrac
    }

    val animAngle by animateFloatAsState(
        targetValue = angleFrac,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "calAngleSweep"
    )
    val animHold by animateFloatAsState(
        targetValue = holdFrac,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "calHoldSweep"
    )

    val (title, subtitle) = when (step) {
        1 -> "Gesto de AVANZAR" to "Inclina la mano hacia adelante o arriba (más de ${gmin.roundToInt()}°) y sostenla quieta."
        2 -> "Gira la muñeca a la IZQUIERDA" to "Como si giraras una perilla. Pasa de ${gmin.roundToInt()}° y sostenla quieta."
        3 -> "¡Bien! Vuelve a neutro" to "Regresa la mano a la posición recta del inicio."
        else -> (if (guided) "Mano quieta" else "Calibrando el neutro") to
            "Pon la mano recta, como si sostuvieras un control, y no la muevas."
    }

    val hintMessage = status.calMsg.takeIf { it.startsWith("Eso") } ?: ""

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Stepper
            if (guided) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val steps = listOf("Neutro", "Avanzar", "Girar")
                    steps.forEachIndexed { idx, label ->
                        val done = idx < activeStepIdx || (step == 3 && idx <= lastGestureStep)
                        val current = idx == activeStepIdx && step != 3
                        StepPill(number = idx + 1, label = label, isDone = done, isCurrent = current)
                    }
                }
            }

            // Animated hand/wrist illustration + dual rings side-by-side or stacked cleanly
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedWristIllustration(
                    step = step,
                    modifier = Modifier.size(width = 148.dp, height = 112.dp)
                )

                // Dual concentric progress rings
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(132.dp)
                ) {
                    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    val outerColor = MaterialTheme.colorScheme.secondary
                    val innerColor = StatusOk

                    Canvas(modifier = Modifier.size(132.dp)) {
                        val outerStroke = 10.dp.toPx()
                        val innerStroke = 8.dp.toPx()
                        val insetOuter = outerStroke / 2f
                        val insetInner = outerStroke + 12.dp.toPx()

                        // Outer track + arc (Inclination)
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(insetOuter, insetOuter),
                            size = Size(size.width - insetOuter * 2, size.height - insetOuter * 2),
                            style = Stroke(width = outerStroke, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = outerColor,
                            startAngle = -90f,
                            sweepAngle = animAngle * 360f,
                            useCenter = false,
                            topLeft = Offset(insetOuter, insetOuter),
                            size = Size(size.width - insetOuter * 2, size.height - insetOuter * 2),
                            style = Stroke(width = outerStroke, cap = StrokeCap.Round)
                        )

                        // Inner track + arc (Hold)
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(insetInner, insetInner),
                            size = Size(size.width - insetInner * 2, size.height - insetInner * 2),
                            style = Stroke(width = innerStroke, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = innerColor,
                            startAngle = -90f,
                            sweepAngle = animHold * 360f,
                            useCenter = false,
                            topLeft = Offset(insetInner, insetInner),
                            size = Size(size.width - insetInner * 2, size.height - insetInner * 2),
                            style = Stroke(width = innerStroke, cap = StrokeCap.Round)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (step == 0) "${(holdFrac * 100).roundToInt()}%" else "${status.relMag.roundToInt()}°",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when (step) {
                                0 -> "quieto"
                                3 -> "vuelve a 0°"
                                else -> "meta ${gmin.roundToInt()}°"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Legend
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDot(color = MaterialTheme.colorScheme.secondary, label = "Inclinación")
                LegendDot(color = StatusOk, label = "Sostener")
            }

            // Animated Title & Instructions
            AnimatedContent(
                targetState = Pair(title, subtitle),
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                label = "calTextTransition"
            ) { (t, s) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = t,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = s,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Correction Hint Banner
            AnimatedVisibility(visible = hintMessage.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = hintMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepPill(
    number: Int,
    label: String,
    isDone: Boolean,
    isCurrent: Boolean
) {
    val bgColor by animateColorAsState(
        targetValue = when {
            isDone -> StatusOk.copy(alpha = 0.2f)
            isCurrent -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "stepPillBg"
    )
    val badgeColor by animateColorAsState(
        targetValue = when {
            isDone -> StatusOk
            isCurrent -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outline
        },
        label = "stepBadgeBg"
    )

    Surface(shape = CircleShape, color = bgColor) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(badgeColor),
                contentAlignment = Alignment.Center
            ) {
                if (isDone) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Text(
                        text = "$number",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else Color.White
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AnimatedWristIllustration(
    step: Int,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "wristAnim")
    val animPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wristPhase"
    )

    val skinColor = Color(0xFFD8A88A)
    val bandColor = MaterialTheme.colorScheme.primary
    val sensorColor = MaterialTheme.colorScheme.secondary
    val accentColor = StatusWarn
    val lineColor = MaterialTheme.colorScheme.outline

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        when (step) {
            2 -> {
                // Front view: rotating wrist like a knob to the left
                val cx = w * 0.5f
                val cy = h * 0.52f
                val rot = -38f * animPhase
                drawCircle(color = skinColor.copy(alpha = 0.45f), radius = h * 0.24f, center = Offset(cx, cy))
                rotate(degrees = rot, pivot = Offset(cx, cy)) {
                    drawRoundRect(
                        color = skinColor,
                        topLeft = Offset(cx - w * 0.28f, cy - h * 0.09f),
                        size = Size(w * 0.56f, h * 0.18f),
                        cornerRadius = CornerRadius(18f, 18f)
                    )
                    drawRoundRect(
                        color = bandColor,
                        topLeft = Offset(cx - w * 0.07f, cy - h * 0.18f),
                        size = Size(w * 0.14f, h * 0.36f),
                        cornerRadius = CornerRadius(12f, 12f)
                    )
                    drawRoundRect(
                        color = sensorColor,
                        topLeft = Offset(cx - w * 0.045f, cy - h * 0.12f),
                        size = Size(w * 0.09f, h * 0.24f),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
                // Rotation arc arrow
                drawArc(
                    color = accentColor,
                    startAngle = -140f,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(cx - h * 0.40f, cy - h * 0.40f),
                    size = Size(h * 0.80f, h * 0.80f),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            else -> {
                // Side view: forearm + bracelet + tilting hand
                val pivotX = w * 0.56f
                val pivotY = h * 0.52f
                val handAngle = when (step) {
                    1 -> -36f * animPhase
                    3 -> -24f * (1f - animPhase)
                    else -> 0f
                }

                // Forearm
                drawRoundRect(
                    color = skinColor,
                    topLeft = Offset(w * 0.06f, pivotY - h * 0.11f),
                    size = Size(w * 0.52f, h * 0.22f),
                    cornerRadius = CornerRadius(24f, 24f)
                )
                // Bracelet strap
                drawRoundRect(
                    color = bandColor,
                    topLeft = Offset(w * 0.42f, pivotY - h * 0.17f),
                    size = Size(w * 0.12f, h * 0.34f),
                    cornerRadius = CornerRadius(12f, 12f)
                )
                // WitMotion sensor module
                drawRoundRect(
                    color = sensorColor,
                    topLeft = Offset(w * 0.445f, pivotY - h * 0.10f),
                    size = Size(w * 0.07f, h * 0.20f),
                    cornerRadius = CornerRadius(6f, 6f)
                )

                // Hand tilting around wrist pivot
                rotate(degrees = handAngle, pivot = Offset(pivotX, pivotY)) {
                    drawRoundRect(
                        color = skinColor,
                        topLeft = Offset(pivotX, pivotY - h * 0.09f),
                        size = Size(w * 0.34f, h * 0.18f),
                        cornerRadius = CornerRadius(20f, 20f)
                    )
                }

                if (step == 0) {
                    // Spirit level bubble under neutral hand
                    val lvlW = w * 0.42f
                    val lvlH = h * 0.12f
                    val lvlX = (w - lvlW) / 2f
                    val lvlY = h * 0.80f
                    drawRoundRect(
                        color = lineColor.copy(alpha = 0.4f),
                        topLeft = Offset(lvlX, lvlY),
                        size = Size(lvlW, lvlH),
                        cornerRadius = CornerRadius(lvlH / 2f, lvlH / 2f)
                    )
                    val bubbleOffset = (animPhase - 0.5f) * 6f
                    drawCircle(
                        color = StatusOk,
                        radius = lvlH * 0.36f,
                        center = Offset(w / 2f + bubbleOffset, lvlY + lvlH / 2f)
                    )
                } else if (step == 3) {
                    // Checkmark badge
                    drawCircle(
                        color = StatusOk,
                        radius = 12.dp.toPx(),
                        center = Offset(w * 0.82f, h * 0.22f)
                    )
                }
            }
        }
    }
}
