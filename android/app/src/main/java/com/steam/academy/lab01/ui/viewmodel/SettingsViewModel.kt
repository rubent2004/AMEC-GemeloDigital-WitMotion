package com.steam.academy.lab01.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.steam.academy.lab01.data.ConnectionState
import com.steam.academy.lab01.data.DiscoveredEsp32
import com.steam.academy.lab01.data.Esp32Discovery
import com.steam.academy.lab01.data.Esp32WifiInfo
import com.steam.academy.lab01.data.RobotConnectionRepository
import com.steam.academy.lab01.data.SettingsRepository
import com.steam.academy.lab01.domain.Ipv4ValidationResult
import com.steam.academy.lab01.domain.Ipv4Validator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val esp32Ip: String = "",
    val pcIp: String = "",
    val esp32Validation: Ipv4ValidationResult = Ipv4ValidationResult(isValid = false),
    val pcValidation: Ipv4ValidationResult = Ipv4ValidationResult(isValid = true),
    val recentIps: List<String> = emptyList(),
    val isScanning: Boolean = false,
    val discoveredDevices: List<DiscoveredEsp32> = emptyList(),
    val scanMessage: String? = null,
    val esp32WifiInfo: Esp32WifiInfo? = null,
    val wifiSsidInput: String = "",
    val wifiPassInput: String = "",
    val wifiStatusMessage: String? = null,
    val isConnectedToEsp32: Boolean = false,
    val darkTheme: Boolean = true,
    val isLoading: Boolean = true,
    val savedFeedback: Boolean = false
) {
    val canSave: Boolean
        get() = esp32Validation.isValid && (pcIp.isBlank() || pcValidation.isValid)
}

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val robotConnectionRepository: RobotConnectionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val savedEsp = settingsRepository.esp32IpFlow.first()
            val savedPc = settingsRepository.pcIpFlow.first()
            val dark = settingsRepository.darkThemeFlow.first()
            _uiState.update {
                it.copy(
                    esp32Ip = savedEsp,
                    pcIp = savedPc,
                    esp32Validation = if (savedEsp.isNotBlank()) Ipv4Validator.validate(savedEsp) else Ipv4ValidationResult(isValid = false, errorMessage = "Ingrese la IP del ESP32"),
                    pcValidation = if (savedPc.isBlank()) Ipv4ValidationResult(isValid = true) else Ipv4Validator.validate(savedPc),
                    darkTheme = dark,
                    isLoading = false
                )
            }
            if (savedEsp.isNotBlank()) {
                refreshEsp32WifiInfo(savedEsp)
            }
        }

        viewModelScope.launch {
            settingsRepository.recentIpsFlow.collect { recents ->
                _uiState.update { it.copy(recentIps = recents) }
            }
        }

        viewModelScope.launch {
            settingsRepository.darkThemeFlow.collect { dark ->
                _uiState.update { it.copy(darkTheme = dark) }
            }
        }

        viewModelScope.launch {
            robotConnectionRepository.connectionState.collect { conn ->
                val connected = conn is ConnectionState.Connected
                _uiState.update { it.copy(isConnectedToEsp32 = connected) }
                if (connected) {
                    val ip = _uiState.value.esp32Ip
                    if (ip.isNotBlank()) refreshEsp32WifiInfo(ip)
                }
            }
        }
    }

    fun onEsp32IpChanged(newIp: String) {
        _uiState.update {
            it.copy(
                esp32Ip = newIp,
                esp32Validation = Ipv4Validator.validate(newIp),
                savedFeedback = false
            )
        }
    }

    fun onPcIpChanged(newIp: String) {
        _uiState.update {
            it.copy(
                pcIp = newIp,
                pcValidation = if (newIp.isBlank()) Ipv4ValidationResult(isValid = true) else Ipv4Validator.validate(newIp),
                savedFeedback = false
            )
        }
    }

    fun onSelectDiscoveredIp(ip: String) {
        onEsp32IpChanged(ip)
        viewModelScope.launch {
            settingsRepository.saveEsp32Ip(ip)
            refreshEsp32WifiInfo(ip)
        }
    }

    fun onScanEsp32() {
        if (_uiState.value.isScanning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, scanMessage = "Buscando ESP32 en la red Wi-Fi…") }
            val found = Esp32Discovery.discover()
            _uiState.update { state ->
                val autoIp = if (found.size == 1) found.first().ip else state.esp32Ip
                state.copy(
                    isScanning = false,
                    discoveredDevices = found,
                    esp32Ip = autoIp,
                    esp32Validation = if (autoIp.isNotBlank()) Ipv4Validator.validate(autoIp) else state.esp32Validation,
                    scanMessage = when {
                        found.isEmpty() -> "No se encontró ningún ESP32. Verifica que estés en la misma red Wi-Fi 2.4 GHz."
                        found.size == 1 -> "ESP32 encontrado en ${found.first().ip}"
                        else -> "${found.size} dispositivos encontrados. Toca uno para elegirlo."
                    }
                )
            }
            if (found.size == 1) {
                settingsRepository.saveEsp32Ip(found.first().ip)
                refreshEsp32WifiInfo(found.first().ip)
            }
        }
    }

    fun onWifiSsidChanged(ssid: String) {
        _uiState.update { it.copy(wifiSsidInput = ssid, wifiStatusMessage = null) }
    }

    fun onWifiPassChanged(pass: String) {
        _uiState.update { it.copy(wifiPassInput = pass, wifiStatusMessage = null) }
    }

    fun onSelectKnownWifi(ssid: String) {
        _uiState.update { it.copy(wifiSsidInput = ssid, wifiStatusMessage = null) }
    }

    fun onSendWifiToEsp32() {
        val ssid = _uiState.value.wifiSsidInput.trim()
        val pass = _uiState.value.wifiPassInput
        if (ssid.isBlank()) {
            _uiState.update { it.copy(wifiStatusMessage = "Escribe el nombre (SSID) de la red Wi-Fi 2.4 GHz") }
            return
        }
        val sent = robotConnectionRepository.sendWifi(ssid, pass)
        _uiState.update {
            it.copy(
                wifiStatusMessage = if (sent) {
                    "Enviado al ESP32: conectando a \"$ssid\"… Conecta tu teléfono a la misma red y pulsa Buscar."
                } else {
                    "Conéctate primero al ESP32 para cambiar su red Wi-Fi."
                }
            )
        }
    }

    fun refreshEsp32WifiInfo(esp32Ip: String = _uiState.value.esp32Ip) {
        if (esp32Ip.isBlank()) return
        viewModelScope.launch {
            val info = Esp32Discovery.fetchWifiInfo(esp32Ip)
            if (info != null) {
                _uiState.update { state ->
                    state.copy(
                        esp32WifiInfo = info,
                        wifiSsidInput = state.wifiSsidInput.ifBlank { info.customSsid.ifBlank { info.currentSsid } }
                    )
                }
            }
        }
    }

    fun onToggleDarkTheme(dark: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveDarkTheme(dark)
        }
    }

    fun onSave(onSaved: () -> Unit = {}) {
        val current = _uiState.value
        val espVal = Ipv4Validator.validate(current.esp32Ip)
        val pcVal = if (current.pcIp.isBlank()) Ipv4ValidationResult(isValid = true) else Ipv4Validator.validate(current.pcIp)

        _uiState.update { it.copy(esp32Validation = espVal, pcValidation = pcVal) }

        if (espVal.isValid && pcVal.isValid) {
            viewModelScope.launch {
                settingsRepository.saveIpSettings(current.esp32Ip.trim(), current.pcIp.trim())
                robotConnectionRepository.updatePcIpIfConnected(current.pcIp.trim())
                _uiState.update { it.copy(savedFeedback = true) }
                onSaved()
            }
        }
    }
}
