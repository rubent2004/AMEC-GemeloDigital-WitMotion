package com.steam.academy.lab01.ui.components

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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PrecisionManufacturing
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.steam.academy.lab01.data.ConnectionState
import com.steam.academy.lab01.data.RobotStatus
import com.steam.academy.lab01.ui.theme.StatusBad
import com.steam.academy.lab01.ui.theme.StatusOk
import com.steam.academy.lab01.ui.theme.StatusWarn

@Composable
fun ExpressiveTopStatusHeader(
    connectionState: ConnectionState,
    status: RobotStatus?,
    esp32Ip: String,
    onToggleConnection: () -> Unit,
    onNavigateToNetwork: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isConnected = connectionState is ConnectionState.Connected
    val isBusy = connectionState is ConnectionState.Connecting || connectionState is ConnectionState.Reconnecting

    val espColor = when (connectionState) {
        is ConnectionState.Connected -> StatusOk
        is ConnectionState.Connecting, is ConnectionState.Reconnecting -> StatusWarn
        is ConnectionState.Error -> StatusBad
        is ConnectionState.Disconnected -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val imuColor = when {
        !isConnected || status == null -> MaterialTheme.colorScheme.onSurfaceVariant
        !status.imuConnected -> StatusBad
        status.imuCalibrated -> StatusOk
        else -> StatusWarn
    }

    val twinColor = when {
        !isConnected || status == null -> MaterialTheme.colorScheme.onSurfaceVariant
        status.isTwinUnicast -> StatusOk
        else -> StatusWarn
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Brand + Connect pill button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PrecisionManufacturing,
                            contentDescription = "AMEC",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Column {
                    Text(
                        text = "AMEC Gemelo",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = if (esp32Ip.isNotBlank()) esp32Ip else "Sin IP configurada",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            ConnectPillButton(
                connectionState = connectionState,
                isConfigured = esp32Ip.isNotBlank(),
                onClick = {
                    if (esp32Ip.isBlank()) onNavigateToNetwork() else onToggleConnection()
                }
            )
        }

        // Scrollable expressive telemetry chips row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TelemetryStatusChip(
                label = when (connectionState) {
                    is ConnectionState.Connected -> "ESP32"
                    is ConnectionState.Connecting -> "Conectando…"
                    is ConnectionState.Reconnecting -> "Reintento ${connectionState.attempt}"
                    is ConnectionState.Error -> "Sin ESP32"
                    is ConnectionState.Disconnected -> "Desconectado"
                },
                dotColor = espColor,
                pulsing = isBusy,
                onClick = onNavigateToNetwork
            )

            TelemetryStatusChip(
                label = when {
                    !isConnected || status == null -> "Brazalete"
                    !status.imuConnected -> "Sin brazalete"
                    status.imuCalibrated -> "Brazalete OK"
                    else -> "Calibrando"
                },
                dotColor = imuColor,
                pulsing = isConnected && status != null && status.imuConnected && !status.imuCalibrated
            )

            TelemetryStatusChip(
                label = when {
                    !isConnected || status == null -> "Gemelo"
                    status.isTwinUnicast -> "Gemelo OK"
                    else -> "Buscando PC"
                },
                dotColor = twinColor,
                pulsing = isConnected && status != null && !status.isTwinUnicast
            )

            WifiRssiChip(
                bars = if (isConnected && status != null) status.wifiBars else 0,
                rssi = if (isConnected && status != null) status.rssi else 0,
                onClick = onNavigateToNetwork
            )
        }
    }
}

@Composable
private fun ConnectPillButton(
    connectionState: ConnectionState,
    isConfigured: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "connectBtnScale"
    )

    val isConnectedOrBusy = connectionState is ConnectionState.Connected ||
        connectionState is ConnectionState.Connecting ||
        connectionState is ConnectionState.Reconnecting

    val containerColor by animateColorAsState(
        targetValue = when {
            !isConfigured -> MaterialTheme.colorScheme.tertiaryContainer
            connectionState is ConnectionState.Connected -> MaterialTheme.colorScheme.surfaceContainerHighest
            isConnectedOrBusy -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.primary
        },
        label = "connectBg"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !isConfigured -> MaterialTheme.colorScheme.onTertiaryContainer
            connectionState is ConnectionState.Connected -> MaterialTheme.colorScheme.onSurface
            isConnectedOrBusy -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onPrimary
        },
        label = "connectFg"
    )

    Surface(
        shape = CircleShape,
        color = containerColor,
        modifier = Modifier
            .scale(scale)
            .clip(CircleShape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (isConnectedOrBusy) Icons.Rounded.LinkOff else Icons.Rounded.Link,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = when {
                    !isConfigured -> "Configurar"
                    connectionState is ConnectionState.Connected -> "Desconectar"
                    isConnectedOrBusy -> "Cancelar"
                    else -> "Conectar"
                },
                style = MaterialTheme.typography.labelLarge,
                color = contentColor
            )
        }
    }
}

@Composable
fun TelemetryStatusChip(
    label: String,
    dotColor: Color,
    pulsing: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "chipPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (pulsing) 0.3f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotPulseAlpha"
    )

    val animatedDotColor by animateColorAsState(targetValue = dotColor, label = "dotColor")

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = if (onClick != null) {
            Modifier.clip(CircleShape).clickable(onClick = onClick)
        } else {
            Modifier
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(animatedDotColor.copy(alpha = if (pulsing) pulseAlpha else 1f))
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun WifiRssiChip(
    bars: Int,
    rssi: Int,
    onClick: () -> Unit
) {
    val activeColor = when {
        bars >= 3 -> StatusOk
        bars == 2 -> StatusWarn
        bars == 1 -> StatusBad
        else -> MaterialTheme.colorScheme.outline
    }
    val inactiveColor = MaterialTheme.colorScheme.outlineVariant

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.clip(CircleShape).clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Canvas(modifier = Modifier.size(width = 16.dp, height = 12.dp)) {
                val barW = size.width / 5.5f
                val gap = barW * 0.45f
                for (i in 0 until 4) {
                    val hFrac = (i + 1) / 4f
                    val barH = size.height * hFrac
                    drawRoundRect(
                        color = if (i < bars) activeColor else inactiveColor,
                        topLeft = Offset(i * (barW + gap), size.height - barH),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                }
            }
            Text(
                text = if (rssi != 0) "$rssi dBm" else "Wi-Fi",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
