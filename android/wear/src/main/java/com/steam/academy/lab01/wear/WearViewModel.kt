package com.steam.academy.lab01.wear

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.steam.academy.lab01.wear.data.PhoneLink
import com.steam.academy.lab01.wear.data.PhoneState
import com.steam.academy.lab01.wear.data.WearSettings
import com.steam.academy.lab01.wear.gesture.CalProgress
import com.steam.academy.lab01.wear.gesture.CalStep
import com.steam.academy.lab01.wear.gesture.Calibrator
import com.steam.academy.lab01.wear.gesture.GestureAngles
import com.steam.academy.lab01.wear.gesture.GestureEngine
import com.steam.academy.lab01.wear.gesture.GestureLimits
import com.steam.academy.lab01.wear.gesture.HandAxes
import com.steam.academy.lab01.wear.gesture.OrientationSource
import com.steam.academy.lab01.wear.gesture.Quat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class WearViewModel(app: Application) : AndroidViewModel(app) {

    private val settings = WearSettings(app)
    private val orientation = OrientationSource(app)
    private val phone = PhoneLink(app)

    val phoneState: StateFlow<PhoneState> = phone.state

    private val _calibrated = MutableStateFlow(false)
    val calibrated: StateFlow<Boolean> = _calibrated.asStateFlow()

    private val _calProgress = MutableStateFlow<CalProgress?>(null)
    val calProgress: StateFlow<CalProgress?> = _calProgress.asStateFlow()

    private val _angles = MutableStateFlow(GestureAngles(0.0, 0.0, 0.0))
    val angles: StateFlow<GestureAngles> = _angles.asStateFlow()

    /** Armado = la inclinacion mueve el robot. Se arma y desarma con un toque. */
    private val _armed = MutableStateFlow(false)
    val armed: StateFlow<Boolean> = _armed.asStateFlow()

    /**
     * Mientras sea true la actividad mantiene la pantalla encendida. Se pone a
     * false sola a los 2 minutos de armar, y entonces vuelve el apagado normal
     * por inactividad del reloj: inclinar la muneca NO cuenta como interaccion
     * para el sistema, asi que sin esto la pantalla se apagaria a los ~15 s en
     * plena maniobra.
     */
    private val _keepScreenOn = MutableStateFlow(false)
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn.asStateFlow()

    /** Se apaga si el canal con el telefono se rompe estando armado. */
    private val _linkLost = MutableStateFlow(false)
    val linkLost: StateFlow<Boolean> = _linkLost.asStateFlow()

    val sensorAvailable: Boolean = orientation.isAvailable
    val usesMagnetometer: Boolean = orientation.usesMagnetometer

    private var neutral: Quat = Quat.IDENTITY
    private var axes: HandAxes = HandAxes()
    private var calibrator: Calibrator? = null
    private var streamJob: Job? = null
    private var keepAwakeJob: Job? = null
    private var seq = 0

    companion object {
        /**
         * 20 Hz hacia el telefono. El telefono reenvia al ESP32 a 100 ms fijos,
         * asi que con 50 ms siempre tiene una muestra fresca de sobra sin
         * gastar enlace Bluetooth de mas.
         */
        const val TILT_PERIOD_MS = 50L

        /** Tope de pantalla encendida sin interaccion, pedido por diseno. */
        const val KEEP_AWAKE_MS = 120_000L

        /** Repreguntar al telefono: rapido si aun no se puede conducir. */
        const val RETRY_POLL_MS = 3_000L
        const val READY_POLL_MS = 10_000L

        /** Ventana en la que se ignoran pulsaciones repetidas de "abrir". */
        const val OPEN_DEBOUNCE_MS = 6_000L
    }

    init {
        viewModelScope.launch {
            settings.calibration.collect { saved ->
                if (saved != null && calibrator == null) {
                    neutral = saved.first
                    axes = saved.second
                    _calibrated.value = true
                }
            }
        }
        viewModelScope.launch {
            orientation.orientation().collect { q -> onOrientation(q) }
        }
    }

    private suspend fun onOrientation(q: Quat) {
        val cal = calibrator
        if (cal != null) {
            if (cal.update(System.currentTimeMillis(), q)) {
                cal.result?.let { r ->
                    neutral = r.neutral
                    axes = r.axes
                    _calibrated.value = true
                    settings.saveCalibration(r.neutral, r.axes)
                }
                _calProgress.value = CalProgress(CalStep.DONE, 1.0, "Listo")
                calibrator = null
            } else {
                _calProgress.value = cal.progress
            }
            return
        }
        if (_calibrated.value) {
            _angles.value = GestureEngine.anglesFrom(neutral, q, axes)
        }
    }

    // ---- Ciclo de vida: el flujo solo vive con la app abierta y la pantalla encendida ----

    private var pollJob: Job? = null

    fun onResumed() {
        phone.start()
        _linkLost.value = false
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            // Se repregunta mientras no se pueda conducir. Sin esto, si el
            // usuario pasa el robot a Manual desde el telefono, el reloj
            // seguiria mostrando "Modo brazalete" hasta salir y volver a entrar.
            while (true) {
                phone.refresh()
                val ready = (phone.state.value as? PhoneState.Ready)?.canDrive == true
                if (ready && _armed.value) return@launch
                delay(if (ready) READY_POLL_MS else RETRY_POLL_MS)
            }
        }
    }

    /**
     * Al pausarse (pantalla apagada o app al fondo) se desarma. Sin esto, al
     * despertar el reloj volveria a conducir solo, sin que nadie lo pida.
     */
    fun onPaused() {
        disarm()
        pollJob?.cancel()
        pollJob = null
        phone.stop()
    }

    fun refreshPhone() {
        viewModelScope.launch { phone.refresh() }
    }

    private val _opening = MutableStateFlow(false)
    val opening: StateFlow<Boolean> = _opening.asStateFlow()

    /**
     * Un solo lanzamiento a la vez. Cada pulsacion manda un ACTION_VIEW al
     * telefono; pulsar varias veces mientras arranca abria una actividad por
     * pulsacion, apiladas una encima de otra.
     *
     * No se espera aqui a que conteste: de eso se encarga el sondeo de
     * onResumed(). La app del telefono puede tardar varios segundos en arrancar,
     * y ademas el primer mensaje a veces no llega a levantar el proceso -- hace
     * falta un segundo envio.
     */
    fun openPhoneApp() {
        if (_opening.value) return
        _opening.value = true
        viewModelScope.launch {
            phone.openPhoneApp()
            delay(OPEN_DEBOUNCE_MS)
            _opening.value = false
        }
    }

    // ---- Armar / desarmar ----

    val canArm: Boolean
        get() = _calibrated.value &&
            (phoneState.value as? PhoneState.Ready)?.canDrive == true

    fun toggleArm() {
        if (_armed.value) disarm() else arm()
    }

    private fun arm() {
        if (!canArm || _armed.value) return
        _armed.value = true
        _linkLost.value = false
        _keepScreenOn.value = true

        keepAwakeJob?.cancel()
        keepAwakeJob = viewModelScope.launch {
            delay(KEEP_AWAKE_MS)
            // Solo se suelta la pantalla: a partir de aqui el reloj la apaga
            // por inactividad, y ese apagado es el que desarma (onPaused).
            _keepScreenOn.value = false
        }

        streamJob?.cancel()
        streamJob = viewModelScope.launch(Dispatchers.Default) {
            if (!phone.openStream()) {
                _linkLost.value = true
                disarm()
                return@launch
            }
            phone.sendArm()
            var nextTickMs = SystemClock.elapsedRealtime()
            while (isActive && _armed.value) {
                val a = _angles.value
                val ok = phone.sendTilt(
                    seq = seq++,
                    tMs = SystemClock.elapsedRealtime(),
                    forward = a.forward.toFloat(),
                    wrist = a.wrist.toFloat(),
                    point = a.point.toFloat(),
                )
                if (!ok) {
                    _linkLost.value = true
                    disarm()
                    return@launch
                }
                // Cadencia absoluta: un tick lento no arrastra a los siguientes.
                nextTickMs += TILT_PERIOD_MS
                val sleepMs = nextTickMs - SystemClock.elapsedRealtime()
                if (sleepMs > 0) delay(sleepMs) else nextTickMs = SystemClock.elapsedRealtime()
            }
        }
    }

    /** El orden importa: bandera, job, y solo entonces avisar al telefono. */
    fun disarm() {
        if (!_armed.value && streamJob == null) {
            _keepScreenOn.value = false
            return
        }
        _armed.value = false
        streamJob?.cancel()
        streamJob = null
        keepAwakeJob?.cancel()
        keepAwakeJob = null
        _keepScreenOn.value = false
        viewModelScope.launch {
            phone.sendDisarm()
            phone.closeStream()
        }
    }

    // ---- Calibracion ----

    /**
     * Pulsacion larga. Desarma primero a proposito: recalibrar el neutro con la
     * mano inclinada redefine el reposo en mitad de una maniobra y deja al robot
     * con una orden que ya no corresponde a ningun gesto.
     */
    fun calibrateNeutral() {
        disarm()
        startCalibration(guided = false)
    }

    /** guided = true ademas aprende los ejes de la mano, como el brazalete. */
    fun startCalibration(guided: Boolean) {
        disarm()
        _calibrated.value = false
        _angles.value = GestureAngles(0.0, 0.0, 0.0)
        calibrator = Calibrator(guided).also { it.restart() }
        _calProgress.value = calibrator?.progress
    }

    fun cancelCalibration() {
        calibrator = null
        _calProgress.value = null
    }

    /** Zona muerta y limite que publica el ESP32; si aun no se saben, los del brazalete. */
    val deadzoneDeg: Double
        get() = (phoneState.value as? PhoneState.Ready)?.deadzoneDeg?.toDouble()
            ?: GestureLimits.DEADZONE_DEG

    val limitDeg: Double
        get() = (phoneState.value as? PhoneState.Ready)?.limitDeg?.toDouble()
            ?: GestureLimits.LIMIT_DEG

    override fun onCleared() {
        super.onCleared()
        disarm()
        phone.stop()
    }
}
