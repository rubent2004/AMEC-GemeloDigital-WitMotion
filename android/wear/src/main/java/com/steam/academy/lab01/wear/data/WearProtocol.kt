package com.steam.academy.lab01.wear.data

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Protocolo entre el reloj y la app del telefono (Data Layer, por Bluetooth).
 *
 * Va en DOS PLANOS a proposito:
 *
 *   - Plano de datos (ChannelClient, ruta PATH_TILT): la inclinacion a 20 Hz.
 *     Un canal es un flujo fiable y ORDENADO, estilo TCP: si el Bluetooth
 *     tropieza no descarta, acumula. Para un robot ese es el modo de fallo
 *     equivocado, asi que el telefono lee el canal lo mas rapido que puede y
 *     se queda SOLO con la trama mas nueva (ver WatchGestureBus en la app del
 *     telefono). Asi el canal se comporta como un flujo de datagramas.
 *
 *   - Plano de control (MessageClient): armar, desarmar, PARAR y el ping/pong.
 *     Cada mensaje es independiente, no hay cola que lo bloquee. Si "parar"
 *     viajara por el canal de datos saldria DETRAS de las tramas viejas: la
 *     orden mas urgente esperando a las menos urgentes.
 *
 * Este archivo esta duplicado en la app del telefono
 * (app/.../data/WearProtocol.kt). Si cambia uno, cambie el otro.
 */
object WearProtocol {

    /**
     * Capacidad que declara la app del telefono en res/values/wear.xml.
     * Con esto el reloj sabe si esta instalada y alcanzable sin ida y vuelta.
     */
    const val CAPABILITY_PHONE = "amec_phone_control"

    /** Enlace profundo para traer la app del telefono al frente. */
    const val PHONE_DEEP_LINK = "amec://control"

    // Plano de control.
    const val PATH_PING = "/amec/ping"
    const val PATH_PONG = "/amec/pong"
    const val PATH_ARM = "/amec/arm"
    const val PATH_DISARM = "/amec/disarm"
    const val PATH_STOP = "/amec/stop"

    // Plano de datos.
    const val PATH_TILT = "/amec/tilt"

    /** seq(4) + tMs(8) + avance(4) + muneca(4) + apuntar(4) */
    const val TILT_FRAME_BYTES = 24

    /**
     * El reloj manda ANGULOS en grados, no (v, w). El telefono aplica la zona
     * muerta, la curva y los topes, porque es quien conoce las constantes que
     * publica el ESP32 y los deslizadores de velocidad. Asi el reloj y el
     * brazalete se sienten igual por construccion, en vez de por copiar
     * numeros a mano en dos sitios.
     *
     * tMs es el reloj monotonico del RELOJ: solo sirve para comparar tramas
     * entre si (diagnostico de ritmo), nunca contra la hora del telefono.
     */
    fun encodeTilt(seq: Int, tMs: Long, forward: Float, wrist: Float, point: Float): ByteArray =
        ByteBuffer.allocate(TILT_FRAME_BYTES).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(seq)
            putLong(tMs)
            putFloat(forward)
            putFloat(wrist)
            putFloat(point)
        }.array()

    data class TiltFrame(
        val seq: Int,
        val tMs: Long,
        val forward: Float,
        val wrist: Float,
        val point: Float,
    )

    fun decodeTilt(bytes: ByteArray): TiltFrame? {
        if (bytes.size < TILT_FRAME_BYTES) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return TiltFrame(b.int, b.long, b.float, b.float, b.float)
    }

    /** conectado(1) + modoBrazalete(1) + dz(4) + lim(4): respuesta al ping. */
    const val PONG_BYTES = 10

    /**
     * El telefono contesta si PUEDE mover el robot ahora mismo, y de paso manda
     * la zona muerta y el limite que publica el ESP32. El reloj los necesita
     * para dibujar los dos anillos del nivel: si usara constantes propias, el
     * anillo dejaria de marcar el punto real de activacion en cuanto alguien
     * cambiara IMU_ZONA_MUERTA_DEG en el firmware.
     */
    fun encodePong(
        robotConnected: Boolean,
        braceletMode: Boolean,
        deadzoneDeg: Float,
        limitDeg: Float,
    ): ByteArray =
        ByteBuffer.allocate(PONG_BYTES).order(ByteOrder.BIG_ENDIAN).apply {
            put(if (robotConnected) 1.toByte() else 0.toByte())
            put(if (braceletMode) 1.toByte() else 0.toByte())
            putFloat(deadzoneDeg)
            putFloat(limitDeg)
        }.array()

    /**
     * [braceletMode] va aqui porque sin el, el reloj se declararia listo y al
     * armar no pasaria nada, sin explicacion: el firmware rechaza los "move"
     * mientras este en modo brazalete, y arranca SIEMPRE en ese modo.
     */
    data class Pong(
        val robotConnected: Boolean,
        val braceletMode: Boolean,
        val deadzoneDeg: Float,
        val limitDeg: Float,
    )

    fun decodePong(bytes: ByteArray): Pong? {
        if (bytes.size < PONG_BYTES) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return Pong(b.get() != 0.toByte(), b.get() != 0.toByte(), b.float, b.float)
    }
}
