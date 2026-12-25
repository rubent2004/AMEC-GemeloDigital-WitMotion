package com.steam.academy.lab01.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.steam.academy.lab01.data.ConnectionState
import com.steam.academy.lab01.ui.components.BraceletLiveDashboard
import com.steam.academy.lab01.ui.components.BraceletSearchingCard
import com.steam.academy.lab01.ui.components.WatchWaitingCard
import com.steam.academy.lab01.ui.components.CalibrationWizardCard
import com.steam.academy.lab01.ui.components.EmergencyStopButton
import com.steam.academy.lab01.ui.components.ExpressiveTopStatusHeader
import com.steam.academy.lab01.ui.components.ManualControlSection
import com.steam.academy.lab01.ui.components.ModeSwitcherPill
import com.steam.academy.lab01.ui.viewmodel.ControlViewModel
import kotlin.math.abs

@Composable
fun ControlScreen(
    viewModel: ControlViewModel,
    hasLocalNetworkPermission: Boolean,
    onRequestLocalNetworkPermission: () -> Unit,
    onNavigateToNetwork: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val status = uiState.lastState
    val isConnected = uiState.connectionState is ConnectionState.Connected
    val isMoving = status != null && (abs(status.v ?: 0.0) > 0.005 || abs(status.w ?: 0.0) > 0.02)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
    ) {
        ExpressiveTopStatusHeader(
            connectionState = uiState.connectionState,
            status = status,
            esp32Ip = uiState.esp32Ip,
            onToggleConnection = {
                if (!hasLocalNetworkPermission) {
                    onRequestLocalNetworkPermission()
                } else {
                    viewModel.onToggleConnection()
                }
            },
            onNavigateToNetwork = onNavigateToNetwork
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Connection Error Banner
            AnimatedVisibility(visible = uiState.connectionState is ConnectionState.Error) {
                val errMsg = (uiState.connectionState as? ConnectionState.Error)?.reason ?: ""
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = errMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (!isConnected) {
                DisconnectedHeroCard(
                    hasIp = uiState.esp32Ip.isNotBlank(),
                    esp32Ip = uiState.esp32Ip,
                    onConnect = {
                        if (!hasLocalNetworkPermission) onRequestLocalNetworkPermission()
                        else viewModel.onToggleConnection()
                    },
                    onOpenNetwork = onNavigateToNetwork
                )
            } else {
                // Hero Mode Switcher: Brazalete vs Manual
                ModeSwitcherPill(
                    braceletMode = uiState.braceletMode,
                    enabled = isConnected,
                    onSelectMode = viewModel::onSetBraceletMode
                )

                // Main Content with expressive slide+fade transition
                AnimatedContent(
                    targetState = uiState.braceletMode,
                    transitionSpec = {
                        if (targetState) {
                            (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { it / 4 } + fadeOut())
                        } else {
                            (slideInHorizontally { it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 4 } + fadeOut())
                        }
                    },
                    label = "modeContentAnim"
                ) { isBraceletMode ->
                    if (isBraceletMode) {
                        when {
                            status == null || !status.imuConnected -> {
                                BraceletSearchingCard(
                                    onSwitchToManual = { viewModel.onSetBraceletMode(false) }
                                )
                            }
                            !status.imuCalibrated -> {
                                CalibrationWizardCard(status = status)
                            }
                            else -> {
                                BraceletLiveDashboard(
                                    status = status,
                                    onRecalibrateNeutral = viewModel::onRecalibrateNeutral,
                                    onConfigureGestures = viewModel::onConfigureGestures
                                )
                            }
                        }
                    } else {
                        ManualControlSection(
                            enabled = uiState.isMotionEnabled,
                            manualInput = uiState.manualInput,
                            activeDirection = uiState.activeDirection,
                            v = uiState.v,
                            w = uiState.w,
                            onSelectInput = viewModel::onSelectManualInput,
                            watchPad = {
                                // Mismo widget que muestra la postura del
                                // WitMotion, alimentado con los angulos del
                                // reloj en vez de con los del ESP32.
                                if (status == null) {
                                    WatchWaitingCard(armed = uiState.watchArmed)
                                } else {
                                    BraceletLiveDashboard(
                                        status = status,
                                        onRecalibrateNeutral = {},
                                        onConfigureGestures = {},
                                        title = "Mando del reloj",
                                        subtitle = if (uiState.watchArmed) {
                                            "Angulos que manda el reloj por Bluetooth"
                                        } else {
                                            "Toque la pantalla del reloj para armar"
                                        },
                                        forwardDeg = uiState.watchForwardDeg,
                                        wristDeg = uiState.watchWristDeg,
                                        pointDeg = uiState.watchPointDeg,
                                        stale = uiState.watchArmed && !uiState.watchLive
                                    )
                                }
                            },
                            onJoystickChanged = viewModel::onJoystickChanged,
                            onJoystickReleased = viewModel::onJoystickReleased,
                            onPressDirection = viewModel::onPressDirection,
                            onReleaseDirection = viewModel::onReleaseDirection,
                            onVChanged = viewModel::onVChanged,
                            onVChangeFinished = viewModel::onVChangeFinished,
                            onWChanged = viewModel::onWChanged,
                            onWChangeFinished = viewModel::onWChangeFinished
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }

        // Persistent Emergency Stop above the floating bottom navigation bar
        if (isConnected) {
            EmergencyStopButton(
                isMoving = isMoving,
                onStop = viewModel::onStopClicked,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun DisconnectedHeroCard(
    hasIp: Boolean,
    esp32Ip: String,
    onConnect: () -> Unit,
    onOpenNetwork: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(64.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WifiFind,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(16.dp)
                )
            }
            Text(
                text = if (hasIp) "Listo para conectar" else "Configura tu ESP32",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (hasIp) {
                    "Conéctate al ESP32 en $esp32Ip para calibrar el brazalete WitMotion o manejar en modo manual."
                } else {
                    "Ve a la pestaña Red para buscar el ESP32 automáticamente o ingresar su IP y Wi-Fi."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = if (hasIp) onConnect else onOpenNetwork,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                Text(
                    text = if (hasIp) "Conectar ahora" else "Ir a Red y Wi-Fi",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
