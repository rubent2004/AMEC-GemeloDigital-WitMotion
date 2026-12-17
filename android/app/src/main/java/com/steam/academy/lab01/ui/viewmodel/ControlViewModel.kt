package com.steam.academy.lab01.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.steam.academy.lab01.data.ConnectionState
import com.steam.academy.lab01.data.RobotConnectionRepository
import com.steam.academy.lab01.data.RobotStatus
import com.steam.academy.lab01.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class Direction {
    NONE, FORWARD, BACKWARD, LEFT, RIGHT
}

data class TrailPoint(val x: Float, val y: Float)

data class OdometryState(
    val x: Float = 0f,
    val y: Float = 0f,
    val theta: Float = (PI / 2.0).toFloat(),
    val trail: List<TrailPoint> = emptyList()
)

data class ControlUiState(
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val lastState: RobotStatus? = null,
    val esp32Ip: String = "",
    val pcIp: String = "",
    val v: Float = 0.18f,
    val w: Float = 1.4f,
    val activeDirection: Direction = Direction.NONE,
    val joystickActive: Boolean = false,
    val useJoystick: Boolean = true,
    val braceletMode: Boolean = true,
    val isMotionEnabled: Boolean = false,
    val isConfigured: Boolean = false
)

class ControlViewModel(
    private val settingsRepository: SettingsRepository,
    private val robotConnectionRepository: RobotConnectionRepository
) : ViewModel() {

    private val _v = MutableStateFlow(0.18f)
    private val _w = MutableStateFlow(1.4f)
    private val _activeDirection = MutableStateFlow(Direction.NONE)
    private val _joystickActive = MutableStateFlow(false)
    private val _desiredBraceletMode = MutableStateFlow(true)
    private val _odometry = MutableStateFlow(OdometryState())
    val odometry: StateFlow<OdometryState> = _odometry.asStateFlow()

    @Volatile
    private var joystickNormX: Float = 0f // +1 right, -1 left
    @Volatile
    private var joystickNormY: Float = 0f // +1 forward, -1 backward

    private var moveLoopJob: Job? = null
    private var lastOdomTimeMs: Long? = null

    companion object {
        const val MOVE_PERIOD_MS = 100L
        private const val MAX_TRAIL_POINTS = 800
    }

    val snackbarErrorFlow: SharedFlow<String> = robotConnectionRepository.errorMessageFlow

    private val manualControlsFlow = combine(
        _v,
        _w,
        _activeDirection,
        _joystickActive,
        settingsRepository.useJoystickFlow
    ) { v, w, activeDir, joyActive, useJoystick ->
        ManualControlParams(v, w, activeDir, joyActive, useJoystick)
    }

    private data class ManualControlParams(
        val v: Float,
        val w: Float,
        val activeDirection: Direction,
        val joystickActive: Boolean,
        val useJoystick: Boolean
    )

    val uiState: StateFlow<ControlUiState> = combine(
        robotConnectionRepository.connectionState,
        robotConnectionRepository.lastState,
        settingsRepository.esp32IpFlow,
        settingsRepository.pcIpFlow,
        combine(manualControlsFlow, _desiredBraceletMode) { m, b -> Pair(m, b) }
    ) { connState, lastState, esp32Ip, pcIp, (manual, desiredBracelet) ->
        val isConnected = connState is ConnectionState.Connected
        val effectiveBraceletMode = if (isConnected && lastState != null) {
            lastState.braceletMode
        } else {
            desiredBracelet
        }

        ControlUiState(
            connectionState = connState,
            lastState = lastState,
            esp32Ip = esp32Ip,
            pcIp = pcIp,
            v = manual.v,
            w = manual.w,
            activeDirection = manual.activeDirection,
            joystickActive = manual.joystickActive,
            useJoystick = manual.useJoystick,
            braceletMode = effectiveBraceletMode,
            isMotionEnabled = isConnected && !effectiveBraceletMode,
            isConfigured = esp32Ip.isNotBlank()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ControlUiState()
    )

    init {
        viewModelScope.launch {
            _v.value = settingsRepository.vFlow.first().toFloat()
            _w.value = settingsRepository.wFlow.first().toFloat()
        }

        // Parada de seguridad al perder la conexión
        viewModelScope.launch {
            robotConnectionRepository.connectionState.collect { state ->
                if (state !is ConnectionState.Connected &&
                    (_activeDirection.value != Direction.NONE || _joystickActive.value)
                ) {
                    stopMotionCycleInternal()
                }
            }
        }

        // Integración de odometría (recorrido estimado) desde las tramas `state`
        viewModelScope.launch(Dispatchers.Default) {
            robotConnectionRepository.lastState.collect { status ->
                if (status != null && status.type == "state") {
                    _desiredBraceletMode.value = status.braceletMode
                    integrateOdometry(status)
                }
            }
        }
    }

    private fun integrateOdometry(status: RobotStatus) {
        val t = status.tMs ?: return
        val prevT = lastOdomTimeMs
        lastOdomTimeMs = t
        if (prevT == null) return

        val dt = ((t - prevT) / 1000.0).coerceIn(0.0, 0.5)
        val v = status.v ?: 0.0
        val w = status.w ?: 0.0

        val cur = _odometry.value
        val newTheta = (cur.theta + w * dt).toFloat()
        val newX = (cur.x + v * cos(newTheta.toDouble()) * dt).toFloat()
        val newY = (cur.y + v * sin(newTheta.toDouble()) * dt).toFloat()

        val lastPt = cur.trail.lastOrNull()
        val updatedTrail = if (lastPt == null || hypot(lastPt.x - newX, lastPt.y - newY) > 0.01f) {
            val next = cur.trail + TrailPoint(newX, newY)
            if (next.size > MAX_TRAIL_POINTS) next.drop(next.size - MAX_TRAIL_POINTS) else next
        } else {
            cur.trail
        }

        _odometry.value = OdometryState(
            x = newX,
            y = newY,
            theta = newTheta,
            trail = updatedTrail
        )
    }

    fun resetOdometry() {
        lastOdomTimeMs = null
        _odometry.value = OdometryState()
    }

    fun onToggleConnection() {
        viewModelScope.launch {
            val esp32Ip = settingsRepository.esp32IpFlow.first()
            val pcIp = settingsRepository.pcIpFlow.first()
            val state = robotConnectionRepository.connectionState.value

            when (state) {
                is ConnectionState.Connected,
                is ConnectionState.Connecting,
                is ConnectionState.Reconnecting -> {
                    stopMotionCycleInternal()
                    robotConnectionRepository.disconnect()
                }
                is ConnectionState.Disconnected,
                is ConnectionState.Error -> {
                    if (esp32Ip.isNotBlank()) {
                        robotConnectionRepository.connect(esp32Ip, pcIp)
                    }
                }
            }
        }
    }

    fun onSetBraceletMode(bracelet: Boolean) {
        stopMotionCycleInternal()
        _desiredBraceletMode.value = bracelet
        robotConnectionRepository.sendMode(bracelet)
    }

    fun onRecalibrateNeutral() {
        robotConnectionRepository.sendCal()
    }

    fun onConfigureGestures() {
        robotConnectionRepository.sendGestos()
    }

    fun onToggleManualStyle(useJoystick: Boolean) {
        stopMotionCycleInternal()
        viewModelScope.launch {
            settingsRepository.saveUseJoystick(useJoystick)
        }
    }

    fun onSavePcIpQuick(ip: String) {
        viewModelScope.launch {
            settingsRepository.savePcIp(ip)
            robotConnectionRepository.updatePcIpIfConnected(ip)
        }
    }

    fun onVChanged(newV: Float) {
        _v.value = newV
    }

    fun onVChangeFinished() {
        viewModelScope.launch {
            settingsRepository.saveSpeeds(_v.value.toDouble(), _w.value.toDouble())
        }
    }

    fun onWChanged(newW: Float) {
        _w.value = newW
    }

    fun onWChangeFinished() {
        viewModelScope.launch {
            settingsRepository.saveSpeeds(_v.value.toDouble(), _w.value.toDouble())
        }
    }

    fun onPressDirection(direction: Direction) {
        if (robotConnectionRepository.connectionState.value !is ConnectionState.Connected) return
        if (uiState.value.braceletMode) return
        if (_activeDirection.value != Direction.NONE && _activeDirection.value != direction) return

        _activeDirection.value = direction
        robotConnectionRepository.allowMoves()
        startDpadLoop(direction)
    }

    fun onReleaseDirection(direction: Direction) {
        if (_activeDirection.value == direction) {
            stopMotionCycleInternal()
        }
    }

    /**
     * Analog joystick vector: [normX] in [-1, 1] (+ right), [normY] in [-1, 1] (+ forward).
     */
    fun onJoystickChanged(normX: Float, normY: Float) {
        if (robotConnectionRepository.connectionState.value !is ConnectionState.Connected) return
        if (uiState.value.braceletMode) return

        joystickNormX = normX.coerceIn(-1f, 1f)
        joystickNormY = normY.coerceIn(-1f, 1f)

        if (!_joystickActive.value) {
            _joystickActive.value = true
            robotConnectionRepository.allowMoves()
            startJoystickLoop()
        }
    }

    fun onJoystickReleased() {
        joystickNormX = 0f
        joystickNormY = 0f
        if (_joystickActive.value) {
            stopMotionCycleInternal()
        }
    }

    fun onStopClicked() {
        stopMotionCycleInternal()
    }

    fun onAppBackgrounded() {
        stopMotionCycleInternal()
    }

    private fun startDpadLoop(direction: Direction) {
        moveLoopJob?.cancel()
        moveLoopJob = viewModelScope.launch(Dispatchers.Default) {
            var nextTickMs = System.currentTimeMillis()
            while (isActive && _activeDirection.value == direction &&
                robotConnectionRepository.connectionState.value is ConnectionState.Connected
            ) {
                sendMoveForDirection(direction)
                nextTickMs += MOVE_PERIOD_MS
                val sleepMs = nextTickMs - System.currentTimeMillis()
                if (sleepMs > 0) delay(sleepMs) else nextTickMs = System.currentTimeMillis()
            }
        }
    }

    private fun startJoystickLoop() {
        moveLoopJob?.cancel()
        moveLoopJob = viewModelScope.launch(Dispatchers.Default) {
            var nextTickMs = System.currentTimeMillis()
            while (isActive && _joystickActive.value &&
                robotConnectionRepository.connectionState.value is ConnectionState.Connected
            ) {
                val cmdV = joystickNormY.toDouble() * _v.value.toDouble()
                val cmdW = -joystickNormX.toDouble() * _w.value.toDouble() // +w is left
                robotConnectionRepository.sendMove(cmdV, cmdW)
                nextTickMs += MOVE_PERIOD_MS
                val sleepMs = nextTickMs - System.currentTimeMillis()
                if (sleepMs > 0) delay(sleepMs) else nextTickMs = System.currentTimeMillis()
            }
        }
    }

    private fun sendMoveForDirection(direction: Direction) {
        val currentV = _v.value.toDouble()
        val currentW = _w.value.toDouble()
        when (direction) {
            Direction.FORWARD -> robotConnectionRepository.sendMove(currentV, 0.0)
            Direction.BACKWARD -> robotConnectionRepository.sendMove(-currentV, 0.0)
            Direction.LEFT -> robotConnectionRepository.sendMove(0.0, currentW)
            Direction.RIGHT -> robotConnectionRepository.sendMove(0.0, -currentW)
            Direction.NONE -> {}
        }
    }

    private fun stopMotionCycleInternal() {
        _activeDirection.value = Direction.NONE
        _joystickActive.value = false
        joystickNormX = 0f
        joystickNormY = 0f
        moveLoopJob?.cancel()
        moveLoopJob = null
        robotConnectionRepository.sendStop()
    }

    override fun onCleared() {
        super.onCleared()
        stopMotionCycleInternal()
    }
}
