package com.steam.academy.lab01.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.steam.academy.lab01.data.ConnectionState
import com.steam.academy.lab01.data.RobotConnectionRepository
import com.steam.academy.lab01.data.RobotStatus
import com.steam.academy.lab01.data.SettingsRepository
import com.steam.academy.lab01.data.WatchGestureBus
import com.steam.academy.lab01.domain.ManualInput
import com.steam.academy.lab01.domain.WatchGesture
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
    val manualInput: ManualInput = ManualInput.JOYSTICK,
    val braceletMode: Boolean = true,
    /** El reloj dijo que esta armado (su dedo es el primer hombre muerto). */
    val watchArmed: Boolean = false,
    /** Armado Y con tramas frescas. Si es false, los angulos de abajo mienten. */
    val watchLive: Boolean = false,
    val watchForwardDeg: Double = 0.0,
    val watchWristDeg: Double = 0.0,
    val watchPointDeg: Double = 0.0,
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
    /**
     * Lo que el USUARIO eligio. Es la autoridad: antes la app adoptaba como
     * propio el modo que reportaba el robot, asi que tras un reinicio del ESP32
     * la interfaz saltaba sola al panel del brazalete y descartaba la eleccion
     * del usuario. Ahora el robot reporta y la app corrige.
     */
    private val _desiredBraceletMode = MutableStateFlow(false)
    private val _watchLive = MutableStateFlow(false)
    private val _odometry = MutableStateFlow(OdometryState())
    val odometry: StateFlow<OdometryState> = _odometry.asStateFlow()

    @Volatile
    private var joystickNormX: Float = 0f // +1 right, -1 left
    @Volatile
    private var joystickNormY: Float = 0f // +1 forward, -1 backward

    private var moveLoopJob: Job? = null
    private var lastOdomTimeMs: Long? = null
    private var lastModeAssertAtMs = 0L

    companion object {
        const val MOVE_PERIOD_MS = 100L
        private const val MAX_TRAIL_POINTS = 800
        private const val MODE_ASSERT_MIN_MS = 1000L
    }

    val snackbarErrorFlow: SharedFlow<String> = robotConnectionRepository.errorMessageFlow

    private val manualControlsFlow = combine(
        _v,
        _w,
        _activeDirection,
        _joystickActive,
        settingsRepository.manualInputFlow
    ) { v, w, activeDir, joyActive, manualInput ->
        ManualControlParams(v, w, activeDir, joyActive, manualInput)
    }

    private data class ManualControlParams(
        val v: Float,
        val w: Float,
        val activeDirection: Direction,
        val joystickActive: Boolean,
        val manualInput: ManualInput
    )

    private data class WatchParams(
        val tilt: WatchGestureBus.Tilt?,
        val armed: Boolean,
        val live: Boolean,
    )

    private val watchFlow = combine(
        WatchGestureBus.tilt,
        WatchGestureBus.armed,
        _watchLive,
    ) { tilt, armed, live -> WatchParams(tilt, armed, live) }

    val uiState: StateFlow<ControlUiState> = combine(
        robotConnectionRepository.connectionState,
        robotConnectionRepository.lastState,
        settingsRepository.esp32IpFlow,
        settingsRepository.pcIpFlow,
        combine(manualControlsFlow, _desiredBraceletMode, watchFlow) { m, b, wa -> Triple(m, b, wa) }
    ) { connState, lastState, esp32Ip, pcIp, (manual, desiredBracelet, watch) ->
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
            manualInput = manual.manualInput,
            braceletMode = effectiveBraceletMode,
            watchArmed = watch.armed,
            watchLive = watch.live,
            watchForwardDeg = watch.tilt?.forward ?: 0.0,
            watchWristDeg = watch.tilt?.wrist ?: 0.0,
            watchPointDeg = watch.tilt?.point ?: 0.0,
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

        observeWatch()

        // Reafirmar el modo elegido en cuanto haya enlace. El ESP32 arranca en
        // manual, pero si alguien lo cambio por consola o desde otro cliente,
        // esto lo devuelve a lo que el usuario pidio.
        viewModelScope.launch {
            robotConnectionRepository.connectionState.collect { state ->
                if (state is ConnectionState.Connected) {
                    robotConnectionRepository.sendMode(_desiredBraceletMode.value)
                    lastModeAssertAtMs = System.currentTimeMillis()
                }
            }
        }

        // Parada de seguridad al perder la conexión
        viewModelScope.launch {
            robotConnectionRepository.connectionState.collect { state ->
                if (state !is ConnectionState.Connected &&
                    (
                        _activeDirection.value != Direction.NONE ||
                            _joystickActive.value ||
                            WatchGestureBus.armed.value
                        )
                ) {
                    stopMotionCycleInternal()
                }
            }
        }

        // Integración de odometría (recorrido estimado) desde las tramas `state`
        viewModelScope.launch(Dispatchers.Default) {
            robotConnectionRepository.lastState.collect { status ->
                if (status != null && status.type == "state") {
                    enforceDesiredMode(status)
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

    fun onSelectManualInput(input: ManualInput) {
        stopMotionCycleInternal()
        viewModelScope.launch {
            settingsRepository.saveManualInput(input)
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

    /**
     * El reloj manda armar o desarmar por mensaje suelto; el flujo de angulos
     * viaja por el canal. Aqui se engancha lo uno con lo otro.
     */
    /**
     * Si el robot dice estar en un modo distinto al elegido, se le corrige. El
     * firmware solo actua si el modo cambia de verdad y despues difunde su
     * estado, asi que converge en un paso; el guardia de 1 s es por si alguna
     * vez no converge, para no mandar una orden por cada trama.
     */
    private fun enforceDesiredMode(status: RobotStatus) {
        if (status.braceletMode == _desiredBraceletMode.value) return
        val now = System.currentTimeMillis()
        if (now - lastModeAssertAtMs < MODE_ASSERT_MIN_MS) return
        lastModeAssertAtMs = now
        robotConnectionRepository.sendMode(_desiredBraceletMode.value)
    }

    private fun observeWatch() {
        viewModelScope.launch {
            WatchGestureBus.armed.collect { armed ->
                if (armed) startWatchLoop() else stopWatchLoopAndHalt()
            }
        }
    }

    private fun watchMayDrive(): Boolean =
        uiState.value.manualInput == ManualInput.WATCH &&
            !uiState.value.braceletMode &&
            robotConnectionRepository.connectionState.value is ConnectionState.Connected

    /**
     * Reusa moveLoopJob a proposito: asi joystick, cruceta y reloj no pueden
     * estar mandando ordenes a la vez por construccion.
     */
    private fun startWatchLoop() {
        if (!watchMayDrive()) return
        robotConnectionRepository.allowMoves()
        moveLoopJob?.cancel()
        moveLoopJob = viewModelScope.launch(Dispatchers.Default) {
            var smoothedV = 0.0
            var smoothedW = 0.0
            var nextTickMs = System.currentTimeMillis()
            while (isActive && WatchGestureBus.armed.value && watchMayDrive()) {
                // Solo la trama mas nueva: el servicio vacia el canal y
                // sobrescribe, asi que aqui nunca se lee una orden vieja.
                val live = WatchGestureBus.isLive()
                _watchLive.value = live
                if (!live) {
                    // Enlace mudo: parar y seguir vigilando por si vuelve.
                    if (smoothedV != 0.0 || smoothedW != 0.0) {
                        smoothedV = 0.0
                        smoothedW = 0.0
                        robotConnectionRepository.sendStop()
                    }
                } else {
                    val tilt = WatchGestureBus.tilt.value
                    val status = robotConnectionRepository.lastState.value
                    val dz = status?.dz ?: 15.0
                    val lim = status?.lim ?: 40.0
                    val forward = tilt?.forward ?: 0.0
                    val turn = WatchGesture.turnOf(tilt?.wrist ?: 0.0, tilt?.point ?: 0.0)
                    // Los topes salen de los deslizadores del modo manual: estan
                    // en la misma pantalla y el usuario espera que manden.
                    val targetV = WatchGesture.normalizedTilt(forward, dz, lim) * _v.value.toDouble()
                    val targetW = WatchGesture.normalizedTilt(turn, dz, lim) * _w.value.toDouble()
                    smoothedV = WatchGesture.smooth(smoothedV, targetV)
                    smoothedW = WatchGesture.smooth(smoothedW, targetW)
                    robotConnectionRepository.sendMove(smoothedV, smoothedW)
                }
                nextTickMs += MOVE_PERIOD_MS
                val sleepMs = nextTickMs - System.currentTimeMillis()
                if (sleepMs > 0) delay(sleepMs) else nextTickMs = System.currentTimeMillis()
            }
            _watchLive.value = false
        }
    }

    private fun stopWatchLoopAndHalt() {
        _watchLive.value = false
        moveLoopJob?.cancel()
        moveLoopJob = null
        robotConnectionRepository.sendStop()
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
        _watchLive.value = false
        // Falla hacia seguro: tras una parada de emergencia hay que volver a
        // armar en el reloj. El reloj seguira mostrando ARMADO hasta que se
        // toque, porque todavia no hay canal de vuelta para avisarle.
        WatchGestureBus.onDisarmed()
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
