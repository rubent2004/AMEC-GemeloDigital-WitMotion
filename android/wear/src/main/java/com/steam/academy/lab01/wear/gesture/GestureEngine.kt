package com.steam.academy.lab01.wear.gesture

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Traduce la orientacion del reloj en ordenes (v, w) para el robot.
 *
 * Replica exactamente la logica del brazalete WitMotion del firmware
 * (AMEC_WitMotion.ino, seccion "GESTOS DEL BRAZALETE"), con las mismas
 * constantes, para que mover la muneca con el reloj se sienta igual que con
 * el brazalete. El reloj NO calcula cinematica: manda (v, w) y el ESP32 sigue
 * siendo la unica fuente de verdad que reparte velocidad a cada rueda.
 *
 * Es Kotlin puro, sin dependencias de Android, para poder probarlo con tests.
 */
object GestureLimits {
    const val DEADZONE_DEG = 15.0        // IMU_ZONA_MUERTA_DEG
    const val LIMIT_DEG = 40.0           // IMU_LIMITE_DEG: aqui, velocidad maxima
    const val EXPONENT = 1.5             // IMU_EXPONENTE: suave al principio
    const val V_MAX = 0.20               // IMU_V_MAX  [m/s]
    const val W_MAX = 1.2                // IMU_W_MAX  [rad/s]
    const val SMOOTH_ACCEL = 0.35        // IMU_SUAVIZADO_ACELERAR
    const val SMOOTH_BRAKE = 0.70        // IMU_SUAVIZADO_FRENAR
    const val CAL_MS = 1000L             // IMU_CAL_MS: quieto este tiempo
    const val CAL_TOLERANCE_DEG = 6.0    // IMU_CAL_TOLERANCIA_DEG
    const val GESTURE_MIN_DEG = 25.0     // IMU_GESTO_MIN_DEG (calibracion guiada)
    const val GESTURE_STILL_MS = 600L    // IMU_GESTO_QUIETO_MS
}

/** Cuaternion unitario. w es la parte real. */
data class Quat(val w: Double, val x: Double, val y: Double, val z: Double) {

    fun conjugate() = Quat(w, -x, -y, -z)

    operator fun times(o: Quat) = Quat(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
    )

    fun normalized(): Quat {
        val n = sqrt(w * w + x * x + y * y + z * z)
        return if (n < 1e-9) IDENTITY else Quat(w / n, x / n, y / n, z / n)
    }

    /**
     * Pasa el cuaternion a vector de rotacion en GRADOS: direccion = eje de
     * giro, longitud = angulo girado. Es el equivalente de rotacionRelativa()
     * en el firmware, y permite proyectar el gesto sobre un eje con producto
     * punto.
     */
    fun toRotationVectorDeg(): V3 {
        val q = normalized()
        // El signo del cuaternion es ambiguo (q y -q son el mismo giro):
        // forzamos w >= 0 para quedarnos siempre con el angulo corto.
        val s = if (q.w < 0) -1.0 else 1.0
        val qw = (q.w * s).coerceIn(-1.0, 1.0)
        val sinHalf = sqrt(1.0 - qw * qw)
        if (sinHalf < 1e-9) return V3(0.0, 0.0, 0.0)
        val angleDeg = Math.toDegrees(2.0 * acos(qw))
        val k = angleDeg / sinHalf
        return V3(q.x * s * k, q.y * s * k, q.z * s * k)
    }

    companion object {
        val IDENTITY = Quat(1.0, 0.0, 0.0, 0.0)
    }
}

data class V3(val x: Double, val y: Double, val z: Double) {
    infix fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun norm() = sqrt(x * x + y * y + z * z)
    fun normalized(): V3 {
        val n = norm()
        return if (n < 1e-9) this else V3(x / n, y / n, z / n)
    }
}

/**
 * Ejes de la mano. Por defecto se asumen los del reloj en la muneca izquierda
 * con la pantalla hacia arriba; la calibracion guiada los reaprende, igual que
 * en el firmware, para que funcione aunque el reloj este girado.
 */
data class HandAxes(
    val forwardAxis: V3 = V3(1.0, 0.0, 0.0),   // inclinar la mano arriba/abajo
    val wristAxis: V3 = V3(0.0, 1.0, 0.0),     // girar la muneca
    val pointAxis: V3 = V3(0.0, 0.0, 1.0),     // apuntar izquierda/derecha
    val learned: Boolean = false,
)

/** Gesto medido, en grados respecto a la postura neutra. */
data class GestureAngles(val forward: Double, val wrist: Double, val point: Double)

/** Lo que se manda al robot, ya suavizado. */
data class DriveCommand(val v: Double, val w: Double)

object GestureEngine {

    /** Gesto actual = rotacion relativa al neutro, proyectada sobre cada eje. */
    fun anglesFrom(neutral: Quat, current: Quat, axes: HandAxes): GestureAngles {
        val relative = (neutral.conjugate() * current).toRotationVectorDeg()
        return GestureAngles(
            forward = relative dot axes.forwardAxis.normalized(),
            wrist = relative dot axes.wristAxis.normalized(),
            point = relative dot axes.pointAxis.normalized(),
        )
    }

    /**
     * Zona muerta + recorte + curva exponencial. Devuelve -1..1.
     * Equivale a inclinacionNormalizada() del firmware.
     */
    fun normalizedTilt(
        angleDeg: Double,
        deadzone: Double = GestureLimits.DEADZONE_DEG,
        limit: Double = GestureLimits.LIMIT_DEG,
        exponent: Double = GestureLimits.EXPONENT,
    ): Double {
        val magnitude = abs(angleDeg)
        if (magnitude < deadzone) return 0.0
        val span = (limit - deadzone).coerceAtLeast(1e-6)
        val t = min((magnitude - deadzone) / span, 1.0)
        return sign(angleDeg) * t.pow(exponent)
    }

    /** Gesto -> velocidad pedida, antes de suavizar. */
    fun targetCommand(
        angles: GestureAngles,
        usePointing: Boolean = true,
        useWristTwist: Boolean = true,
    ): DriveCommand {
        val forward = normalizedTilt(angles.forward)
        val wrist = if (useWristTwist) normalizedTilt(angles.wrist) else 0.0
        val point = if (usePointing) normalizedTilt(angles.point) else 0.0
        // Igual que el firmware: manda el gesto mas marcado de los dos giros.
        val turn = if (abs(point) >= abs(wrist)) point else wrist
        return DriveCommand(forward * GestureLimits.V_MAX, turn * GestureLimits.W_MAX)
    }

    /** Acelera despacio, frena rapido. Equivale a suavizar() del firmware. */
    fun smooth(current: Double, target: Double): Double {
        val k = if (abs(target) > abs(current)) {
            GestureLimits.SMOOTH_ACCEL
        } else {
            GestureLimits.SMOOTH_BRAKE
        }
        return current + (target - current) * k
    }

    fun smooth(current: DriveCommand, target: DriveCommand) =
        DriveCommand(smooth(current.v, target.v), smooth(current.w, target.w))
}
