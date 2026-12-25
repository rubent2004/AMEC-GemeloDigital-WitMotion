package com.steam.academy.lab01.data

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lo ultimo que dijo el reloj.
 *
 * Es un singleton de proceso porque hay dos duenos: WearListenerService, que
 * lo crea el sistema y no pasa por AppContainer, y ControlViewModel.
 *
 * AQUI SE RESUELVE EL BLOQUEO DE CABEZA DE LINEA. El canal de Wear es fiable y
 * ordenado: si el Bluetooth tropieza, acumula en vez de descartar. El lector
 * del servicio vacia el canal lo mas rapido que puede y SOLO SOBRESCRIBE esta
 * variable; quien conduce lee cada 100 ms y por tanto nunca ve una trama vieja,
 * aunque lleguen diez de golpe. No hace falta comparar marcas de tiempo entre
 * dispositivos, que de todas formas no son comparables.
 */
object WatchGestureBus {

    /** Angulos en grados respecto al neutro del reloj, sin curva ni topes. */
    data class Tilt(
        val forward: Double,
        val wrist: Double,
        val point: Double,
        val seq: Int,
        /** Reloj del TELEFONO al recibirla: sirve para detectar enlace muerto. */
        val arrivedAtMs: Long,
    )

    /** Si no llega nada en este tiempo, la fuente se da por perdida. */
    const val STALE_MS = 300L

    private val _tilt = MutableStateFlow<Tilt?>(null)
    val tilt: StateFlow<Tilt?> = _tilt.asStateFlow()

    /** El reloj dijo que esta armado: su dedo es el primer hombre muerto. */
    private val _armed = MutableStateFlow(false)
    val armed: StateFlow<Boolean> = _armed.asStateFlow()

    /** Diagnostico: tramas perdidas detectadas por saltos en la secuencia. */
    private val _dropped = MutableStateFlow(0)
    val dropped: StateFlow<Int> = _dropped.asStateFlow()

    private var lastSeq: Int? = null

    fun onTilt(frame: WearProtocol.TiltFrame) {
        val previous = lastSeq
        if (previous != null && frame.seq > previous + 1) {
            _dropped.value += frame.seq - previous - 1
        }
        lastSeq = frame.seq
        _tilt.value = Tilt(
            forward = frame.forward.toDouble(),
            wrist = frame.wrist.toDouble(),
            point = frame.point.toDouble(),
            seq = frame.seq,
            arrivedAtMs = SystemClock.elapsedRealtime(),
        )
    }

    fun onArmed() {
        lastSeq = null
        _dropped.value = 0
        _armed.value = true
    }

    /** Desarmar borra la inclinacion: si no, el pad se quedaria mintiendo. */
    fun onDisarmed() {
        _armed.value = false
        _tilt.value = null
        lastSeq = null
    }

    /**
     * true solo si el reloj esta armado Y su ultima trama es reciente. Es lo
     * que debe gobernar tanto el envio de ordenes como el dibujo del pad: con
     * el enlace caido los angulos se congelan y el dibujo aparentaria que el
     * usuario sigue haciendo el gesto.
     */
    fun isLive(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        if (!_armed.value) return false
        val t = _tilt.value ?: return false
        return nowMs - t.arrivedAtMs <= STALE_MS
    }
}
