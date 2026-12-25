package com.steam.academy.lab01.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.steam.academy.lab01.data.RobotStatus
import com.steam.academy.lab01.domain.WatchGesture
import com.steam.academy.lab01.ui.theme.StatusOk
import com.steam.academy.lab01.ui.theme.StatusWarn
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Shown when connected to ESP32 in Bracelet Mode, but BWT901CL is not connected yet.
 */
@Composable
fun BraceletSearchingCard(
    onSwitchToManual: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "btSonar")
    val pulse1 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "pulse1"
    )
    val pulse2 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, delayMillis = 600, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "pulse2"
    )

    val ringColor = MaterialTheme.colorScheme.secondary

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(120.dp)) {
                Canvas(modifier = Modifier.size(120.dp)) {
                    val maxR = size.minDimension / 2f
                    drawCircle(
                        color = ringColor.copy(alpha = (1f - pulse1) * 0.45f),
                        radius = maxR * (0.35f + 0.65f * pulse1),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = ringColor.copy(alpha = (1f - pulse2) * 0.45f),
                        radius = maxR * (0.35f + 0.65f * pulse2),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.BluetoothSearching,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            Text(
                text = "Buscando el brazalete…",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Enciende el BWT901CL (luz azul parpadeando) cerca del ESP32. Se conecta automáticamente.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            FilledTonalButton(
                onClick = onSwitchToManual,
                shape = CircleShape
            ) {
                Icon(Icons.Rounded.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Cambiar a Control Manual")
            }
        }
    }
}

/**
 * Shown when Bracelet Mode is active and BWT901CL is calibrated.
 * Displays the live Gesture Radar Pad, 3 gesture meters, and calibration buttons.
 */
@Composable
fun BraceletLiveDashboard(
    status: RobotStatus,
    onRecalibrateNeutral: () -> Unit,
    onConfigureGestures: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Mando del brazalete",
    subtitle: String = "Lo que interpreta el ESP32 en tiempo real",
    // Por omision, los angulos del brazalete que publica el ESP32. El reloj
    // pasa los suyos: sus angulos no pasan por el ESP32, asi que si el widget
    // solo leyera `status` no habria forma de mostrarlos.
    forwardDeg: Double = status.gAvance,
    wristDeg: Double = status.gMuneca,
    pointDeg: Double = status.gApuntar,
    /** Fuente muda: los angulos estan congelados y el pad mentiria. */
    stale: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    val lim = status.lim.coerceAtLeast(1.0).toFloat()
    val dz = status.dz.toFloat()
    val gA = forwardDeg.toFloat()
    val gM = wristDeg.toFloat()
    val gP = pointDeg.toFloat()

    // Normalize pad coordinates: X = turn (-left, +right), Y = forward (-up, +down)
    //
    // OJO: manda el giro MAS MARCADO de los dos, no la suma. Antes se sumaban,
    // y eso hacia que el punto saliera de la zona muerta sin que el robot se
    // moviera: dos gestos de 10 grados sumaban 20 y cruzaban el anillo, pero la
    // ley de control (firmware y reloj) toma el maximo, y 10 < 15 no mueve
    // nada. El dibujo marcaba un arranque que no ocurria.
    val turn = WatchGesture.turnOf(gM.toDouble(), gP.toDouble()).toFloat()
    var rawX = (-turn / lim)
    var rawY = (-gA / lim)
    val mag = hypot(rawX, rawY)
    if (mag > 1f) {
        rawX /= mag
        rawY /= mag
    }

    val animX by animateFloatAsState(
        targetValue = rawX,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "padX"
    )
    val animY by animateFloatAsState(
        targetValue = rawY,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "padY"
    )
    val isInDeadzone = abs(gA) < dz && abs(gM) < dz && abs(gP) < dz

    val safetyMessage = when {
        stale -> "Sin senal de la fuente de gestos: el robot esta detenido."
        status.blocked -> "Seguro activo: vuelve la mano a neutro para mover el robot."
        status.wd == true -> "Parada por seguridad (watchdog): faltaron tramas del brazalete."
        else -> ""
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AnimatedVisibility(visible = safetyMessage.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = safetyMessage,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        }

        // Main Gesture Radar Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (isInDeadzone) MaterialTheme.colorScheme.surfaceContainerHigh else StatusOk.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = if (stale) "SIN SENAL" else if (isInDeadzone) "NEUTRO" else "ACTIVO",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isInDeadzone) MaterialTheme.colorScheme.onSurfaceVariant else StatusOk,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                // Radar Pad Canvas
                val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
                val ringBorder = MaterialTheme.colorScheme.outlineVariant
                val deadzoneColor = MaterialTheme.colorScheme.surfaceContainerHigh
                val vectorColor = MaterialTheme.colorScheme.primary
                val puckColor = if (isInDeadzone) MaterialTheme.colorScheme.outline else StatusOk

                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(210.dp)) {
                    Canvas(modifier = Modifier.size(210.dp)) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val r = size.minDimension / 2f - 8.dp.toPx()

                        // Pad background & border
                        drawCircle(color = bgColor, radius = r, center = Offset(cx, cy))
                        drawCircle(color = ringBorder, radius = r, center = Offset(cx, cy), style = Stroke(width = 2.dp.toPx()))

                        // Deadzone circle
                        val dzR = (dz / lim).coerceIn(0.1f, 0.8f) * r
                        drawCircle(color = deadzoneColor, radius = dzR, center = Offset(cx, cy))
                        drawCircle(color = ringBorder.copy(alpha = 0.5f), radius = dzR, center = Offset(cx, cy), style = Stroke(width = 1.dp.toPx()))

                        // Crosshair axes
                        drawLine(ringBorder.copy(alpha = 0.45f), Offset(cx - r, cy), Offset(cx + r, cy), strokeWidth = 1.dp.toPx())
                        drawLine(ringBorder.copy(alpha = 0.45f), Offset(cx, cy - r), Offset(cx, cy + r), strokeWidth = 1.dp.toPx())

                        // Vector line & glowing puck
                        val px = cx + animX * r
                        val py = cy + animY * r
                        if (!isInDeadzone) {
                            drawLine(
                                color = vectorColor,
                                start = Offset(cx, cy),
                                end = Offset(px, py),
                                strokeWidth = 4.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(puckColor.copy(alpha = 0.45f), Color.Transparent),
                                    center = Offset(px, py),
                                    radius = 28.dp.toPx()
                                ),
                                radius = 28.dp.toPx(),
                                center = Offset(px, py)
                            )
                        }
                        drawCircle(color = puckColor, radius = 12.dp.toPx(), center = Offset(px, py))
                        drawCircle(color = Color.White.copy(alpha = 0.8f), radius = 4.dp.toPx(), center = Offset(px, py))
                    }

                    // Directional micro-labels
                    Text(
                        "ADELANTE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp)
                    )
                    Text(
                        "ATRÁS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
                    )
                    Text(
                        "IZQ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
                    )
                    Text(
                        "DER",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp)
                    )
                }

                // 3 Gesture meters
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GestureMeterRow(label = "Avanzar", sub = "adelante / arriba", degrees = gA, limit = lim, accent = MaterialTheme.colorScheme.primary)
                    GestureMeterRow(label = "Girar muñeca", sub = "+ izquierda", degrees = gM, limit = lim, accent = MaterialTheme.colorScheme.secondary)
                    GestureMeterRow(label = "Apuntar", sub = "+ izquierda", degrees = gP, limit = lim, accent = StatusWarn)
                }
            }
        }

        // Calibration Action Pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onRecalibrateNeutral()
                },
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.weight(1f).height(50.dp)
            ) {
                Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Neutro", style = MaterialTheme.typography.labelLarge)
            }
            FilledTonalButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onConfigureGestures()
                },
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.weight(1f).height(50.dp)
            ) {
                Icon(Icons.Rounded.Gesture, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Gestos", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun GestureMeterRow(
    label: String,
    sub: String,
    degrees: Float,
    limit: Float,
    accent: Color
) {
    val norm = (degrees / limit).coerceIn(-1f, 1f)
    val animNorm by animateFloatAsState(
        targetValue = norm,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "gestureBar"
    )
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.width(96.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(text = sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(CircleShape)
        ) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(size.height / 2f))
            val mid = size.width / 2f
            val barW = abs(animNorm) * mid
            val left = if (animNorm >= 0f) mid else mid - barW
            if (barW > 1f) {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(left, 0f),
                    size = Size(barW, size.height),
                    cornerRadius = CornerRadius(size.height / 2f)
                )
            }
            drawLine(
                color = Color.White.copy(alpha = 0.35f),
                start = Offset(mid, 0f),
                end = Offset(mid, size.height),
                strokeWidth = 1.5.dp.toPx()
            )
        }
        Text(
            text = "${if (degrees >= 0) "+" else ""}${degrees.roundToInt()}°",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.width(42.dp)
        )
    }
}

/**
 * Se muestra mientras el modo reloj esta elegido pero todavia no hay un estado
 * del ESP32 del que sacar la zona muerta y el limite. Sin esos dos numeros el
 * pad no podria dibujar sus anillos a escala.
 */
@Composable
fun WatchWaitingCard(
    armed: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Mando del reloj",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (armed) {
                    "Reloj armado. Esperando telemetria del robot."
                } else {
                    "Abra AMEC en el reloj y toque la pantalla para armar."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
