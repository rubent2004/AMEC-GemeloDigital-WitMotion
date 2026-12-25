package com.steam.academy.lab01.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.material.icons.rounded.ControlCamera
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.steam.academy.lab01.domain.ManualInput
import com.steam.academy.lab01.ui.viewmodel.Direction
import java.util.Locale
import kotlin.math.hypot

@Composable
fun ManualControlSection(
    enabled: Boolean,
    manualInput: ManualInput,
    activeDirection: Direction,
    v: Float,
    w: Float,
    onSelectInput: (ManualInput) -> Unit,
    /**
     * Pad del reloj. Lo pone ControlScreen porque necesita `status` (de ahi
     * salen la zona muerta y el limite) y los angulos que llegan del reloj.
     */
    watchPad: @Composable () -> Unit,
    onJoystickChanged: (Float, Float) -> Unit,
    onJoystickReleased: () -> Unit,
    onPressDirection: (Direction) -> Unit,
    onReleaseDirection: (Direction) -> Unit,
    onVChanged: (Float) -> Unit,
    onVChangeFinished: () -> Unit,
    onWChanged: (Float) -> Unit,
    onWChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Control Pad Card (Joystick or D-Pad)
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Tres mandos ya no caben al lado del titulo: van en su
                // propia fila para que no se desborden en pantallas estrechas.
                Text(
                    text = "Control Manual",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                ) {
                    FilterChip(
                        selected = manualInput == ManualInput.JOYSTICK,
                        onClick = { onSelectInput(ManualInput.JOYSTICK) },
                        label = { Text("Joystick", style = MaterialTheme.typography.labelMedium) },
                        leadingIcon = { Icon(Icons.Rounded.RadioButtonChecked, null, modifier = Modifier.size(16.dp)) },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = manualInput == ManualInput.DPAD,
                        onClick = { onSelectInput(ManualInput.DPAD) },
                        label = { Text("Cruceta", style = MaterialTheme.typography.labelMedium) },
                        leadingIcon = { Icon(Icons.Rounded.ControlCamera, null, modifier = Modifier.size(16.dp)) },
                        shape = CircleShape
                    )
                    FilterChip(
                        selected = manualInput == ManualInput.WATCH,
                        onClick = { onSelectInput(ManualInput.WATCH) },
                        label = { Text("Reloj", style = MaterialTheme.typography.labelMedium) },
                        leadingIcon = { Icon(Icons.Rounded.Watch, null, modifier = Modifier.size(16.dp)) },
                        shape = CircleShape
                    )
                }

                AnimatedContent(
                    targetState = manualInput,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "manualStyleAnim"
                ) { input ->
                    when (input) {
                        ManualInput.JOYSTICK -> AnalogJoystickPad(
                            enabled = enabled,
                            onChanged = onJoystickChanged,
                            onReleased = onJoystickReleased
                        )
                        ManualInput.DPAD -> ExpressiveDPad(
                            enabled = enabled,
                            activeDirection = activeDirection,
                            onPress = onPressDirection,
                            onRelease = onReleaseDirection
                        )
                        // El reloj no se toca desde aqui: se arma en la muneca.
                        ManualInput.WATCH -> watchPad()
                    }
                }
            }
        }

        // Expressive Speed Sliders Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SpeedSliderRow(
                    title = "Velocidad lineal (v)",
                    valueText = String.format(Locale.US, "%.2f m/s", v),
                    value = v,
                    range = 0.05f..0.30f,
                    onValueChange = onVChanged,
                    onValueChangeFinished = onVChangeFinished
                )
                SpeedSliderRow(
                    title = "Velocidad de giro (w)",
                    valueText = String.format(Locale.US, "%.1f rad/s", w),
                    value = w,
                    range = 0.3f..3.0f,
                    onValueChange = onWChanged,
                    onValueChangeFinished = onWChangeFinished
                )
            }
        }
    }
}

@Composable
private fun SpeedSliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = range
        )
    }
}

/**
 * Tactile 2D Analog Joystick that consumes drag gestures so parent scroll never interrupts control.
 */
@Composable
private fun AnalogJoystickPad(
    enabled: Boolean,
    onChanged: (Float, Float) -> Unit,
    onReleased: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var targetX by remember { mutableFloatStateOf(0f) }
    var targetY by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    val animX by animateFloatAsState(
        targetValue = targetX,
        animationSpec = if (isDragging) spring(stiffness = Spring.StiffnessHigh) else spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "joyX"
    )
    val animY by animateFloatAsState(
        targetValue = targetY,
        animationSpec = if (isDragging) spring(stiffness = Spring.StiffnessHigh) else spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "joyY"
    )

    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val borderColor = if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant
    val accentColor = if (enabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(220.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = size.width / 2f - 32.dp.toPx()

                fun updateFromOffset(pos: Offset) {
                    val dx = pos.x - center.x
                    val dy = pos.y - center.y
                    val dist = hypot(dx, dy)
                    val clampedDist = dist.coerceAtMost(maxR)
                    val scale = if (dist > 0.001f) clampedDist / dist else 0f
                    val nx = (dx * scale) / maxR
                    val ny = (dy * scale) / maxR
                    targetX = nx
                    targetY = ny
                    // +Y is forward (screen up is -ny)
                    onChanged(nx, -ny)
                }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isDragging = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    updateFromOffset(down.position)

                    try {
                        drag(down.id) { change ->
                            change.consume()
                            updateFromOffset(change.position)
                        }
                    } finally {
                        isDragging = false
                        targetX = 0f
                        targetY = 0f
                        onReleased()
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.size(220.dp)) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val outerR = size.minDimension / 2f - 6.dp.toPx()
            val travelR = outerR - 28.dp.toPx()

            drawCircle(color = bgColor, radius = outerR, center = Offset(cx, cy))
            drawCircle(color = borderColor.copy(alpha = 0.6f), radius = outerR, center = Offset(cx, cy), style = Stroke(width = 2.dp.toPx()))
            drawCircle(color = borderColor.copy(alpha = 0.2f), radius = outerR * 0.55f, center = Offset(cx, cy), style = Stroke(width = 1.dp.toPx()))
            drawLine(borderColor.copy(alpha = 0.25f), Offset(cx - outerR, cy), Offset(cx + outerR, cy), 1.dp.toPx())
            drawLine(borderColor.copy(alpha = 0.25f), Offset(cx, cy - outerR), Offset(cx, cy + outerR), 1.dp.toPx())

            val knobX = cx + animX * travelR
            val knobY = cy + animY * travelR

            if (isDragging) {
                drawLine(
                    color = accentColor.copy(alpha = 0.7f),
                    start = Offset(cx, cy),
                    end = Offset(knobX, knobY),
                    strokeWidth = 6.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.45f), Color.Transparent),
                        center = Offset(knobX, knobY),
                        radius = 44.dp.toPx()
                    ),
                    radius = 44.dp.toPx(),
                    center = Offset(knobX, knobY)
                )
            }

            drawCircle(color = accentColor, radius = 28.dp.toPx(), center = Offset(knobX, knobY))
            drawCircle(color = Color.White.copy(alpha = 0.25f), radius = 14.dp.toPx(), center = Offset(knobX, knobY))
        }
    }
}

/**
 * Expressive 4-way tactile D-Pad that consumes touch events so scrolling cannot cancel presses.
 */
@Composable
private fun ExpressiveDPad(
    enabled: Boolean,
    activeDirection: Direction,
    onPress: (Direction) -> Unit,
    onRelease: (Direction) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(vertical = 8.dp)
    ) {
        DPadKey(
            icon = Icons.Rounded.KeyboardArrowUp,
            label = "Adelante",
            isActive = activeDirection == Direction.FORWARD,
            enabled = enabled,
            onPress = { onPress(Direction.FORWARD) },
            onRelease = { onRelease(Direction.FORWARD) }
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DPadKey(
                icon = Icons.Rounded.KeyboardArrowLeft,
                label = "Izq",
                isActive = activeDirection == Direction.LEFT,
                enabled = enabled,
                onPress = { onPress(Direction.LEFT) },
                onRelease = { onRelease(Direction.LEFT) }
            )
            Box(modifier = Modifier.size(56.dp))
            DPadKey(
                icon = Icons.Rounded.KeyboardArrowRight,
                label = "Der",
                isActive = activeDirection == Direction.RIGHT,
                enabled = enabled,
                onPress = { onPress(Direction.RIGHT) },
                onRelease = { onRelease(Direction.RIGHT) }
            )
        }
        DPadKey(
            icon = Icons.Rounded.KeyboardArrowDown,
            label = "Atrás",
            isActive = activeDirection == Direction.BACKWARD,
            enabled = enabled,
            onPress = { onPress(Direction.BACKWARD) },
            onRelease = { onRelease(Direction.BACKWARD) }
        )
    }
}

@Composable
private fun DPadKey(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    enabled: Boolean,
    onPress: () -> Unit,
    onRelease: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (isActive) 0.91f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "dpadScale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)
            isActive -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "dpadBg"
    )
    val fgColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            isActive -> MaterialTheme.colorScheme.onSecondary
            else -> MaterialTheme.colorScheme.onSurface
        },
        label = "dpadFg"
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = bgColor,
        tonalElevation = if (isActive) 6.dp else 2.dp,
        modifier = Modifier
            .size(width = 86.dp, height = 66.dp)
            .scale(scale)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPress()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            if (event.changes.all { !it.pressed }) break
                        }
                    } finally {
                        onRelease()
                    }
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(imageVector = icon, contentDescription = label, tint = fgColor, modifier = Modifier.size(34.dp))
        }
    }
}
