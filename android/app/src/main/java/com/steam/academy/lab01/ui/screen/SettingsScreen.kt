package com.steam.academy.lab01.ui.screen

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiProtectedSetup
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.steam.academy.lab01.ui.theme.StatusOk
import com.steam.academy.lab01.ui.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onSavedAndConnect: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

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
                text = "Red y Wi-Fi",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Elige la IP del ESP32, la red Wi-Fi y la PC de CoppeliaSim",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 1. Phone Wi-Fi Picker Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Icon(
                            imageVector = Icons.Rounded.Wifi,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(10.dp).size(22.dp)
                        )
                    }
                    Column {
                        Text("Wi-Fi del teléfono", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("Conéctate a la misma red 2.4 GHz del ESP32", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = {
                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            Intent(Settings.Panel.ACTION_WIFI)
                        } else {
                            Intent(Settings.ACTION_WIFI_SETTINGS)
                        }
                        runCatching { context.startActivity(intent) }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                        }
                    },
                    shape = CircleShape
                ) {
                    Text("Elegir")
                }
            }
        }

        // 2. ESP32 IP + Auto-Discovery Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary)
                        Text("IP del ESP32", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                    FilledTonalButton(
                        onClick = viewModel::onScanEsp32,
                        enabled = !uiState.isScanning,
                        shape = CircleShape
                    ) {
                        if (uiState.isScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Buscando…")
                        } else {
                            Icon(Icons.Rounded.Radar, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Buscar ESP32")
                        }
                    }
                }

                AnimatedVisibility(visible = !uiState.scanMessage.isNullOrBlank()) {
                    Text(
                        text = uiState.scanMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.discoveredDevices.isNotEmpty()) StatusOk else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Discovered devices chips
                if (uiState.discoveredDevices.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        uiState.discoveredDevices.forEach { dev ->
                            AssistChip(
                                onClick = { viewModel.onSelectDiscoveredIp(dev.ip) },
                                label = { Text("${dev.name} · ${dev.ip}") },
                                leadingIcon = { Icon(Icons.Rounded.CheckCircle, null, tint = StatusOk, modifier = Modifier.size(16.dp)) },
                                shape = CircleShape
                            )
                        }
                    }
                }

                val espError = uiState.esp32Validation.errorMessage
                OutlinedTextField(
                    value = uiState.esp32Ip,
                    onValueChange = viewModel::onEsp32IpChanged,
                    label = { Text("Dirección IP del ESP32") },
                    placeholder = { Text("192.168.1.42") },
                    singleLine = true,
                    isError = uiState.esp32Ip.isNotBlank() && espError != null,
                    supportingText = if (uiState.esp32Ip.isNotBlank() && espError != null) {
                        { Text(espError) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // Recent IPs
                if (uiState.recentIps.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Recientes:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        uiState.recentIps.forEach { ip ->
                            AssistChip(
                                onClick = { viewModel.onSelectDiscoveredIp(ip) },
                                label = { Text(ip) },
                                shape = CircleShape
                            )
                        }
                    }
                }

                // Optional PC IP for CoppeliaSim
                val pcError = uiState.pcValidation.errorMessage
                OutlinedTextField(
                    value = uiState.pcIp,
                    onValueChange = viewModel::onPcIpChanged,
                    label = { Text("IP de la PC con CoppeliaSim (opcional)") },
                    placeholder = { Text("Vacío = autodescubrimiento") },
                    leadingIcon = { Icon(Icons.Rounded.Computer, null) },
                    singleLine = true,
                    isError = uiState.pcIp.isNotBlank() && pcError != null,
                    supportingText = if (uiState.pcIp.isNotBlank() && pcError != null) {
                        { Text(pcError) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = { viewModel.onSave(onSavedAndConnect) },
                    enabled = uiState.canSave,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Icon(Icons.Rounded.Save, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (uiState.savedFeedback) "Guardado" else "Guardar IPs")
                }
            }
        }

        // 3. Configure ESP32 Wi-Fi Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Router, null, tint = MaterialTheme.colorScheme.tertiary)
                    Column {
                        Text("Red Wi-Fi del ESP32", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        val info = uiState.esp32WifiInfo
                        Text(
                            text = if (info != null && info.currentSsid.isNotBlank()) {
                                "Conectado a ${info.currentSsid} (${info.rssi} dBm)"
                            } else {
                                "Cambia la red 2.4 GHz a la que se conecta el ESP32"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Known networks chips from ESP32 /api/wifi
                val known = uiState.esp32WifiInfo?.knownNetworks.orEmpty()
                if (known.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        known.forEach { ssid ->
                            AssistChip(
                                onClick = { viewModel.onSelectKnownWifi(ssid) },
                                label = { Text(ssid) },
                                shape = CircleShape
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = uiState.wifiSsidInput,
                    onValueChange = viewModel::onWifiSsidChanged,
                    label = { Text("Nombre de red Wi-Fi (SSID 2.4 GHz)") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = uiState.wifiPassInput,
                    onValueChange = viewModel::onWifiPassChanged,
                    label = { Text("Contraseña Wi-Fi") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                FilledTonalButton(
                    onClick = viewModel::onSendWifiToEsp32,
                    enabled = uiState.isConnectedToEsp32 && uiState.wifiSsidInput.isNotBlank(),
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Rounded.WifiProtectedSetup, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Enviar Wi-Fi al ESP32")
                }

                AnimatedVisibility(visible = !uiState.wifiStatusMessage.isNullOrBlank()) {
                    Text(
                        text = uiState.wifiStatusMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        // 4. Theme Appearance Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.DarkMode, null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("Tema oscuro", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("Diseño nocturno de alto contraste", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Switch(
                    checked = uiState.darkTheme,
                    onCheckedChange = viewModel::onToggleDarkTheme
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}
