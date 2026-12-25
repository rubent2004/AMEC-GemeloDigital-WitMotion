package com.steam.academy.lab01.wear.gesture

/**
 * Calibracion, con los mismos pasos que el firmware (enum PasoCal):
 *
 *   NEUTRO         mantener la mano quieta 1 s -> se guarda la postura neutra
 *   GESTO_AVANCE   (guiada) inclinar la mano arriba y aguantar
 *   GESTO_MUNECA   (guiada) girar la muneca y aguantar
 *   VOLVER_NEUTRO  volver a la postura de reposo
 *   LISTA
 *
 * La calibracion guiada APRENDE los ejes de la mano, igual que el brazalete,
 * para que funcione aunque el reloj este puesto torcido o en la otra muneca.
 * Si solo se hace el neutro, se usan los ejes por defecto.
 */
enum class CalStep { NEUTRAL, GESTURE_FORWARD, GESTURE_WRIST, BACK_TO_NEUTRAL, DONE }

data class CalProgress(
    val step: CalStep,
    val fraction: Double,          // 0..1 de lo que lleva el paso actual
    val message: String,
)

data class CalResult(val neutral: Quat, val axes: HandAxes)

class Calibrator(private val guided: Boolean) {

    private var step = CalStep.NEUTRAL
    private var stepStartMs = 0L
    private var reference: Quat? = null
    private var samples = 0
    private var accum = doubleArrayOf(0.0, 0.0, 0.0, 0.0)

    private var neutral: Quat? = null
    private var forwardAxis: V3? = null
    private var wristAxis: V3? = null

    private var candidate: V3? = null
    private var stillSinceMs = 0L

    var progress = CalProgress(CalStep.NEUTRAL, 0.0, "Mantenga la mano quieta")
        private set

    var result: CalResult? = null
        private set

    fun restart() {
        step = CalStep.NEUTRAL
        stepStartMs = 0L
        reference = null
        samples = 0
        accum = doubleArrayOf(0.0, 0.0, 0.0, 0.0)
        neutral = null
        forwardAxis = null
        wristAxis = null
        candidate = null
        result = null
        progress = CalProgress(CalStep.NEUTRAL, 0.0, "Mantenga la mano quieta")
    }

    /** Se llama con cada lectura del sensor. Devuelve true cuando termina. */
    fun update(nowMs: Long, q: Quat): Boolean {
        when (step) {
            CalStep.NEUTRAL, CalStep.BACK_TO_NEUTRAL -> collectStillPose(nowMs, q)
            CalStep.GESTURE_FORWARD -> collectGesture(nowMs, q, forward = true)
            CalStep.GESTURE_WRIST -> collectGesture(nowMs, q, forward = false)
            CalStep.DONE -> return true
        }
        return step == CalStep.DONE
    }

    /** Promedia la postura mientras no se mueva mas de la tolerancia. */
    private fun collectStillPose(nowMs: Long, q: Quat) {
        val ref = reference
        if (ref == null || stepStartMs == 0L) {
            reference = q
            stepStartMs = nowMs
            samples = 1
            accum = doubleArrayOf(q.w, q.x, q.y, q.z)
            progress = CalProgress(step, 0.0, stillMessage())
            return
        }
        val movedDeg = (ref.conjugate() * q).toRotationVectorDeg().norm()
        if (movedDeg > GestureLimits.CAL_TOLERANCE_DEG) {
            // Se movio: vuelta a empezar, como hace el firmware.
            reference = q
            stepStartMs = nowMs
            samples = 1
            accum = doubleArrayOf(q.w, q.x, q.y, q.z)
            progress = CalProgress(step, 0.0, "Se movio, empezamos de nuevo")
            return
        }
        // El signo del cuaternion es ambiguo: alinear antes de promediar.
        val s = if (q.w * ref.w + q.x * ref.x + q.y * ref.y + q.z * ref.z < 0) -1.0 else 1.0
        accum[0] += q.w * s; accum[1] += q.x * s; accum[2] += q.y * s; accum[3] += q.z * s
        samples++

        val elapsed = nowMs - stepStartMs
        progress = CalProgress(step, (elapsed.toDouble() / GestureLimits.CAL_MS).coerceIn(0.0, 1.0), stillMessage())
        if (elapsed < GestureLimits.CAL_MS) return

        val avg = Quat(accum[0] / samples, accum[1] / samples, accum[2] / samples, accum[3] / samples).normalized()
        if (step == CalStep.NEUTRAL) {
            neutral = avg
            advanceTo(if (guided) CalStep.GESTURE_FORWARD else CalStep.DONE)
        } else {
            advanceTo(CalStep.DONE)
        }
    }

    /** Espera un gesto marcado y sostenido; su eje de giro es el que se aprende. */
    private fun collectGesture(nowMs: Long, q: Quat, forward: Boolean) {
        val base = neutral ?: return
        val rel = (base.conjugate() * q).toRotationVectorDeg()
        val label = if (forward) "Incline la mano hacia arriba" else "Gire la muneca"

        if (rel.norm() < GestureLimits.GESTURE_MIN_DEG) {
            candidate = null
            stillSinceMs = 0L
            progress = CalProgress(step, 0.0, label)
            return
        }
        val prev = candidate
        if (prev == null || (prev.normalized() dot rel.normalized()) < 0.95) {
            candidate = rel
            stillSinceMs = nowMs
            progress = CalProgress(step, 0.0, "Aguante asi")
            return
        }
        val held = nowMs - stillSinceMs
        progress = CalProgress(step, (held.toDouble() / GestureLimits.GESTURE_STILL_MS).coerceIn(0.0, 1.0), "Aguante asi")
        if (held < GestureLimits.GESTURE_STILL_MS) return

        val axis = rel.normalized()
        if (forward) {
            forwardAxis = axis
            advanceTo(CalStep.GESTURE_WRIST)
        } else {
            // Ortogonalizar respecto al eje de avance: dos gestos nunca salen
            // perfectamente perpendiculares y si se parecen, se pisan.
            val f = forwardAxis ?: V3(1.0, 0.0, 0.0)
            val d = axis dot f
            val ortho = V3(axis.x - d * f.x, axis.y - d * f.y, axis.z - d * f.z)
            wristAxis = if (ortho.norm() < 0.2) axis else ortho.normalized()
            advanceTo(CalStep.BACK_TO_NEUTRAL)
        }
    }

    private fun advanceTo(next: CalStep) {
        step = next
        stepStartMs = 0L
        reference = null
        samples = 0
        candidate = null
        if (next == CalStep.DONE) {
            val f = forwardAxis
            val wr = wristAxis
            val axes = if (f != null && wr != null) {
                // El eje de "apuntar" sale del producto vectorial de los otros dos.
                val p = V3(
                    f.y * wr.z - f.z * wr.y,
                    f.z * wr.x - f.x * wr.z,
                    f.x * wr.y - f.y * wr.x,
                ).normalized()
                HandAxes(f, wr, p, learned = true)
            } else {
                HandAxes()
            }
            result = CalResult(neutral ?: Quat.IDENTITY, axes)
            progress = CalProgress(CalStep.DONE, 1.0, "Listo")
        }
    }

    private fun stillMessage() =
        if (step == CalStep.NEUTRAL) "Mantenga la mano quieta" else "Vuelva a la postura de reposo"
}
