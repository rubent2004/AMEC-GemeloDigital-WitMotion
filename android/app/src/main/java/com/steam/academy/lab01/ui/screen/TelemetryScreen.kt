package com.steam.academy.lab01.ui.screen

import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Memory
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.steam.academy.lab01.data.RobotStatus
import com.steam.academy.lab01.ui.theme.StatusOk
import com.steam.academy.lab01.ui.theme.StatusWarn
import com.steam.academy.lab01.ui.viewmodel.ControlViewModel
import com.steam.academy.lab01.ui.viewmodel.OdometryState
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs

@Composable
fun TelemetryScreen(
    viewModel: ControlViewModel,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val odometry by viewModel.odometry.collectAsStateWithLifecycle()
    val status = uiState.lastState

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column {
            Text(
                text = "Telemetría y Gemelo",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Odometría estimada, cinemática diferencial y sensor IMU",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 1. Live Odometry Canvas Card
        OdometryCanvasCard(
            odometry = odometry,
            onClear = viewModel::resetOdometry
        )

        // 2. Differential Kinematics Card (v, w, wL, wR)
        KinematicsCard(status = status)

        // 3. CoppeliaSim Digital Twin Link Card
        DigitalTwinLinkCard(status = status)

        // 4. Raw IMU Angles Card (Roll, Pitch, Yaw)
        RawImuCard(status = status)

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun OdometryCanvasCard(
    odometry: OdometryState,
    onClear: () -> Unit
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val trailColor = MaterialTheme.colorScheme.secondary
    val robotAccent = MaterialTheme.colorScheme.primary
    val robotBody = MaterialTheme.colorScheme.surfaceContainerHighest
    val canvasBg = MaterialTheme.colorScheme.surfaceContainerLowest

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Recorrido estimado",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = String.format(Locale.US, "x: %.2f m · y: %.2f m", odometry.x, odometry.y),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(
                    onClick = onClear,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Borrar", style = MaterialTheme.typography.labelMedium)
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(canvasBg)
            ) {
                val scale = 140.dp.toPx() / 2.2f // pixels per meter
                val cx = size.width / 2f
                val cy = size.height / 2f
                val camX = odometry.x
                val camY = odometry.y

                fun toPx(wx: Float, wy: Float): Offset =
                    Offset(cx + (wx - camX) * scale, cy - (wy - camY) * scale)

                // 25 cm grid
                val stepPx = 0.25f * scale
                val ox = (((cx - camX * scale) % stepPx) + stepPx) % stepPx
                val oy = (((cy + camY * scale) % stepPx) + stepPx) % stepPx
                var gx = ox
                while (gx < size.width) {
                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1.dp.toPx())
                    gx += stepPx
                }
                var gy = oy
                while (gy < size.height) {
                    drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1.dp.toPx())
                    gy += stepPx
                }

                // Trail path
                if (odometry.trail.size > 1) {
                    val path = Path()
                    odometry.trail.forEachIndexed { i, pt ->
                        val p = toPx(pt.x, pt.y)
                        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    }
                    drawPath(
                        path = path,
                        color = trailColor,
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // Robot top-down icon
                val rPos = toPx(odometry.x, odometry.y)
                val deg = ((-odometry.theta + PI / 2.0) * 180.0 / PI).toFloat()
                rotate(degrees = deg, pivot = rPos) {
                    val rw = 24.dp.toPx()
                    val rh = 30.dp.toPx()
                    drawRoundRect(
                        color = robotBody,
                        topLeft = Offset(rPos.x - rw / 2f, rPos.y - rh / 2f),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(6.dp.toPx())
                    )
                    drawRoundRect(
                        color = robotAccent,
                        topLeft = Offset(rPos.x - rw / 2f, rPos.y - rh / 2f),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(6.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    // Wheels
                    drawRect(Color.Black, Offset(rPos.x - rw / 2f - 4.dp.toPx(), rPos.y - 4.dp.toPx()), Size(4.dp.toPx(), 12.dp.toPx()))
                    drawRect(Color.Black, Offset(rPos.x + rw / 2f, rPos.y - 4.dp.toPx()), Size(4.dp.toPx(), 12.dp.toPx()))
                    // Heading triangle
                    val arrow = Path().apply {
                        moveTo(rPos.x, rPos.y - rh / 2f - 8.dp.toPx())
                        lineTo(rPos.x - 6.dp.toPx(), rPos.y - rh / 2f - 1.dp.toPx())
                        lineTo(rPos.x + 6.dp.toPx(), rPos.y - rh / 2f - 1.dp.toPx())
                        close()
                    }
                    drawPath(arrow, color = robotAccent)
                }
            }
        }
    }
}

@Composable
private fun KinematicsCard(status: RobotStatus?) {
    val v = (status?.v ?: 0.0).toFloat()
    val w = (status?.w ?: 0.0).toFloat()
    val wL = (status?.wL ?: 0.0).toFloat()
    val wR = (status?.wR ?: 0.0).toFloat()
    val vmax = (status?.vmax ?: 0.30).coerceAtLeast(0.1).toFloat()
    val wmax = (status?.wmax ?: 1.5).coerceAtLeast(0.5).toFloat()

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Cinemática diferencial",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            BiBarRow(
                label = "Avance (v)",
                valueText = String.format(Locale.US, "%+.2f m/s", v),
                fraction = (v / vmax).coerceIn(-1f, 1f),
                color = MaterialTheme.colorScheme.primary
            )
            BiBarRow(
                label = "Giro (w)",
                valueText = String.format(Locale.US, "%+.2f rad/s", w),
                fraction = (-w / wmax).coerceIn(-1f, 1f),
                color = MaterialTheme.colorScheme.secondary
            )

            // Left / Right wheel speed cards
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WheelSpeedPill(
                    title = "Rueda Izq (wL)",
                    speed = wL,
                    modifier = Modifier.weight(1f)
                )
                WheelSpeedPill(
                    title = "Rueda Der (wR)",
                    speed = wR,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BiBarRow(
    label: String,
    valueText: String,
    fraction: Float,
    color: Color
) {
    val animFrac by animateFloatAsState(
        targetValue = fraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "biBar"
    )
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(CircleShape)
        ) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(size.height / 2f))
            val mid = size.width / 2f
            val wPx = abs(animFrac) * mid
            val left = if (animFrac >= 0f) mid else mid - wPx
            if (wPx > 1f) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, 0f),
                    size = Size(wPx, size.height),
                    cornerRadius = CornerRadius(size.height / 2f)
                )
            }
            drawLine(Color.White.copy(alpha = 0.35f), Offset(mid, 0f), Offset(mid, size.height), 1.5.dp.toPx())
        }
    }
}

@Composable
private fun WheelSpeedPill(
    title: String,
    speed: Float,
    modifier: Modifier = Modifier
) {
    val accent = if (speed >= 0f) StatusOk else StatusWarn
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = String.format(Locale.US, "%+.1f", speed),
                style = MaterialTheme.typography.headlineSmall,
                color = accent
            )
            Text("rad/s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DigitalTwinLinkCard(status: RobotStatus?) {
    val isUnicast = status?.isTwinUnicast == true
    val infinite = rememberInfiniteTransition(label = "twinPacket")
    val progress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "packetProgress"
    )
    val lineColor = if (isUnicast) StatusOk else StatusWarn

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Enlace CoppeliaSim (UDP 20 Hz)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                        Text("ESP32", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }

                Canvas(modifier = Modifier.weight(1f).height(24.dp).padding(horizontal = 10.dp)) {
                    val y = size.height / 2f
                    drawLine(lineColor.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    val dotX = progress * size.width
                    drawCircle(color = lineColor, radius = 5.dp.toPx(), center = Offset(dotX, y))
                }

                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Computer, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                        Text("PC", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }

            Text(
                text = when {
                    status == null -> "Conéctate al ESP32 para ver el estado del gemelo."
                    isUnicast -> "Enviando directo a ${status.twin} (unicast 20 Hz)."
                    else -> "Modo broadcast (${status.twin ?: ":5005"}). Abre la escena en CoppeliaSim y pulsa Play."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RawImuCard(status: RobotStatus?) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Ángulos crudos BWT901CL",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AngleBadge("Roll", status?.roll, Modifier.weight(1f))
                AngleBadge("Pitch", status?.pitch, Modifier.weight(1f))
                AngleBadge("Yaw", status?.yaw, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AngleBadge(label: String, value: Double?, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value?.let { String.format(Locale.US, "%.0f°", it) } ?: "—",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
