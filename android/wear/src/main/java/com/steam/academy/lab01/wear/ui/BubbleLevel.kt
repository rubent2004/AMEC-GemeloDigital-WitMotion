package com.steam.academy.lab01.wear.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import com.steam.academy.lab01.wear.gesture.GestureEngine
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Nivel de burbuja INVERTIDO: el punto va hacia la accion, no hacia donde
 * flotaria una burbuja de verdad.
 *
 * En un nivel fisico la burbuja se va al lado alto, al reves de la inclinacion.
 * Aqui se hace al reves a proposito, como una bola sobre un plato: inclinar la
 * mano hacia adelante lleva el punto hacia la flecha de arriba. Ademas usa las
 * MISMAS formulas de signo que el pad del telefono (BraceletDashboard):
 *
 *     x = -giro / limite        y = -avance / limite
 *
 * Si las dos pantallas no coincidieran, depurar los signos en hardware seria
 * adivinar.
 *
 * El anillo interior es la zona muerta y marca el punto exacto en el que
 * empieza el movimiento. Para que no mienta, el giro se reduce igual que en la
 * ley de control: el gesto MAS MARCADO de los dos (muneca o apuntar), no la
 * suma. Con la suma, dos gestos de 10 grados sumarian 20 y el punto saldria del
 * anillo sin que el robot se moviera, que es justo lo que este dibujo existe
 * para evitar.
 */
@Composable
fun BubbleLevel(
    forwardDeg: Double,
    wristDeg: Double,
    pointDeg: Double,
    deadzoneDeg: Double,
    limitDeg: Double,
    armed: Boolean,
    modifier: Modifier = Modifier,
) {
    val turnDeg = if (abs(pointDeg) >= abs(wristDeg)) pointDeg else wristDeg

    val active = armed && (
        GestureEngine.normalizedTilt(forwardDeg, deadzoneDeg, limitDeg) != 0.0 ||
            GestureEngine.normalizedTilt(turnDeg, deadzoneDeg, limitDeg) != 0.0
        )

    val haptic = LocalHapticFeedback.current
    LaunchedEffect(active) {
        // Se siente el umbral: cruzar la zona muerta es el instante en el que el
        // robot empieza a moverse, y mirando el reloj de reojo no se ve.
        if (active) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    val limit = limitDeg.coerceAtLeast(1.0)
    val rawX = (-turnDeg / limit).toFloat()
    val rawY = (-forwardDeg / limit).toFloat()
    // Recortar el vector, no cada eje por separado: por ejes, el punto podria
    // salirse del circulo en las diagonales.
    val mag = hypot(rawX, rawY)
    val k = if (mag > 1f) 1f / mag else 1f

    val dotX by animateFloatAsState(
        targetValue = rawX * k,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
        label = "bubbleX",
    )
    val dotY by animateFloatAsState(
        targetValue = rawY * k,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
        label = "bubbleY",
    )

    val ring = MaterialTheme.colors.onSurface.copy(alpha = 0.25f)
    val dzRing = MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
    val idleArrow = MaterialTheme.colors.onSurface.copy(alpha = 0.3f)
    val accent = MaterialTheme.colors.primary
    val idleDot = MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
    val disarmedDot = MaterialTheme.colors.onSurface.copy(alpha = 0.25f)

    Box(modifier = modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val dzRadius = radius * (deadzoneDeg / limit).toFloat().coerceIn(0.05f, 0.95f)

            drawCircle(ring, radius = radius, center = center, style = Stroke(width = 3f))
            drawCircle(dzRing, radius = dzRadius, center = center, style = Stroke(width = 2f))

            // Cruz tenue: ayuda a juzgar si el punto esta centrado de verdad.
            drawLine(ring, Offset(center.x - 7f, center.y), Offset(center.x + 7f, center.y), strokeWidth = 2f)
            drawLine(ring, Offset(center.x, center.y - 7f), Offset(center.x, center.y + 7f), strokeWidth = 2f)

            // Flechas de accion, justo fuera del circulo, en las cuatro posiciones.
            val lit = active
            arrow(center, radius, Dir.UP, if (lit && dotY < 0f) accent else idleArrow)
            arrow(center, radius, Dir.DOWN, if (lit && dotY > 0f) accent else idleArrow)
            arrow(center, radius, Dir.LEFT, if (lit && dotX < 0f) accent else idleArrow)
            arrow(center, radius, Dir.RIGHT, if (lit && dotX > 0f) accent else idleArrow)

            val dotColor = when {
                !armed -> disarmedDot
                active -> accent
                else -> idleDot
            }
            val pos = Offset(center.x + dotX * radius, center.y + dotY * radius)
            if (active) drawCircle(dotColor.copy(alpha = 0.22f), radius = 24f, center = pos)
            drawCircle(dotColor, radius = 12f, center = pos)
        }
    }
}

private enum class Dir { UP, DOWN, LEFT, RIGHT }

/** Triangulo pequeno apuntando hacia afuera, pegado al anillo exterior. */
private fun DrawScope.arrow(center: Offset, radius: Float, dir: Dir, color: Color) {
    val gap = 13f
    val h = 11f
    val halfBase = 8f
    val tipDistance = radius + gap + h
    val baseDistance = radius + gap

    fun at(along: Float, across: Float): Offset = when (dir) {
        Dir.UP -> Offset(center.x + across, center.y - along)
        Dir.DOWN -> Offset(center.x + across, center.y + along)
        Dir.LEFT -> Offset(center.x - along, center.y + across)
        Dir.RIGHT -> Offset(center.x + along, center.y + across)
    }

    val path = Path().apply {
        val tip = at(tipDistance, 0f)
        val a = at(baseDistance, -halfBase)
        val b = at(baseDistance, halfBase)
        moveTo(tip.x, tip.y)
        lineTo(a.x, a.y)
        lineTo(b.x, b.y)
        close()
    }
    drawPath(path, color)
}
