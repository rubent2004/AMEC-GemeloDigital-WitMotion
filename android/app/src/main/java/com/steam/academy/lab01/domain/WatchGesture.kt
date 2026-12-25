package com.steam.academy.lab01.domain

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign

/**
 * Convierte los angulos que manda el reloj en una orden (v, w).
 *
 * El reparto de trabajo es deliberado: el RELOJ hace la fusion de sensores, el
 * neutro, los ejes de la mano y la proyeccion en tres angulos; el TELEFONO
 * aplica zona muerta, curva y topes. Asi los numeros que gobiernan la
 * sensacion salen de un solo sitio -- la zona muerta y el limite vienen del
 * ESP32, y la velocidad maxima de los deslizadores del modo manual -- en vez de
 * estar copiados a mano en el reloj.
 *
 * Esta curva esta duplicada en GestureEngine del modulo del reloj, que la usa
 * para dibujar el nivel de burbuja. No hay modulo compartido todavia; la
 * duplicacion la vigila WatchGestureTest, que fija los mismos valores de
 * referencia que GestureEngineTest. Si se tocan las constantes de un lado sin
 * el otro, falla un test en vez de salir un robot que se mueve distinto segun
 * quien mire.
 */
object WatchGesture {

    const val EXPONENT = 1.5          // IMU_EXPONENTE
    const val SMOOTH_ACCEL = 0.35     // IMU_SUAVIZADO_ACELERAR
    const val SMOOTH_BRAKE = 0.70     // IMU_SUAVIZADO_FRENAR

    /** Zona muerta + recorte + curva. Devuelve -1..1. */
    fun normalizedTilt(
        angleDeg: Double,
        deadzoneDeg: Double,
        limitDeg: Double,
        exponent: Double = EXPONENT,
    ): Double {
        val magnitude = abs(angleDeg)
        if (magnitude < deadzoneDeg) return 0.0
        val span = (limitDeg - deadzoneDeg).coerceAtLeast(1e-6)
        val t = min((magnitude - deadzoneDeg) / span, 1.0)
        return sign(angleDeg) * t.pow(exponent)
    }

    /**
     * De los dos giros manda el MAS MARCADO, no la suma. Igual que el firmware,
     * e igual que el anillo del nivel de burbuja del reloj: si el dibujo sumara
     * y la orden tomara el maximo, el anillo dejaria de marcar el punto real en
     * el que el robot arranca.
     */
    fun turnOf(wristDeg: Double, pointDeg: Double): Double =
        if (abs(pointDeg) >= abs(wristDeg)) pointDeg else wristDeg

    /** Acelera despacio, frena rapido. */
    fun smooth(current: Double, target: Double): Double {
        val k = if (abs(target) > abs(current)) SMOOTH_ACCEL else SMOOTH_BRAKE
        return current + (target - current) * k
    }
}
