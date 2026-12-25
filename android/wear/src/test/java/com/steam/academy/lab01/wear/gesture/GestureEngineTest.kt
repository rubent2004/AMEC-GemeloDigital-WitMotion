package com.steam.academy.lab01.wear.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.cos

class GestureEngineTest {

    /** Giro de [deg] grados alrededor del eje X, como cuaternion. */
    private fun rotX(deg: Double): Quat {
        val h = Math.toRadians(deg) / 2
        return Quat(cos(h), sin(h), 0.0, 0.0)
    }

    @Test
    fun `dentro de la zona muerta no hay movimiento`() {
        assertEquals(0.0, GestureEngine.normalizedTilt(0.0), 1e-9)
        assertEquals(0.0, GestureEngine.normalizedTilt(14.9), 1e-9)
        assertEquals(0.0, GestureEngine.normalizedTilt(-14.9), 1e-9)
    }

    @Test
    fun `en el limite se llega al maximo y no se pasa`() {
        assertEquals(1.0, GestureEngine.normalizedTilt(40.0), 1e-9)
        assertEquals(1.0, GestureEngine.normalizedTilt(90.0), 1e-9)
        assertEquals(-1.0, GestureEngine.normalizedTilt(-90.0), 1e-9)
    }

    @Test
    fun `la curva es suave al principio por el exponente`() {
        // A mitad de recorrido (27,5 grados) un mapeo lineal daria 0,5.
        // Con exponente 1,5 tiene que dar claramente menos.
        val mid = GestureEngine.normalizedTilt(27.5)
        assertTrue("esperaba < 0,5 pero fue $mid", mid < 0.5)
        assertTrue(mid > 0.3)
    }

    @Test
    fun `la velocidad nunca supera los limites del brazalete`() {
        val extreme = GestureAngles(forward = 180.0, wrist = 180.0, point = 180.0)
        val cmd = GestureEngine.targetCommand(extreme)
        assertTrue(abs(cmd.v) <= GestureLimits.V_MAX + 1e-9)
        assertTrue(abs(cmd.w) <= GestureLimits.W_MAX + 1e-9)
    }

    @Test
    fun `frena mas rapido de lo que acelera`() {
        val accel = GestureEngine.smooth(0.0, 1.0)
        val brake = GestureEngine.smooth(1.0, 0.0)
        assertEquals(GestureLimits.SMOOTH_ACCEL, accel, 1e-9)
        assertEquals(1.0 - GestureLimits.SMOOTH_BRAKE, brake, 1e-9)
        assertTrue("frenar debe mover mas que acelerar", (1.0 - brake) > accel)
    }

    @Test
    fun `el gesto se mide respecto al neutro, no al cero absoluto`() {
        // Neutro con la mano ya inclinada 30 grados: en esa misma postura el
        // gesto tiene que ser cero, que es justo el punto de la calibracion.
        val neutral = rotX(30.0)
        val angles = GestureEngine.anglesFrom(neutral, rotX(30.0), HandAxes())
        assertEquals(0.0, angles.forward, 1e-6)

        // Y 20 grados mas alla del neutro se miden como 20, no como 50.
        val moved = GestureEngine.anglesFrom(neutral, rotX(50.0), HandAxes())
        assertEquals(20.0, moved.forward, 1e-4)
    }

    @Test
    fun `la calibracion del neutro necesita la mano quieta`() {
        val cal = Calibrator(guided = false)
        var t = 0L
        // Quieto durante mas de CAL_MS -> termina.
        var done = false
        while (t <= GestureLimits.CAL_MS + 100 && !done) {
            done = cal.update(t, rotX(10.0))
            t += 20
        }
        assertTrue("deberia haber terminado", done)
        assertEquals(10.0, cal.result!!.neutral.toRotationVectorDeg().x, 1e-3)
    }

    @Test
    fun `si la mano se mueve, la calibracion se reinicia`() {
        val cal = Calibrator(guided = false)
        var t = 0L
        // Se mueve mas que la tolerancia en cada lectura: nunca debe terminar.
        var done = false
        var swing = 0.0
        while (t <= GestureLimits.CAL_MS * 3) {
            swing = if (swing > 0) -20.0 else 20.0
            done = cal.update(t, rotX(swing))
            if (done) break
            t += 20
        }
        assertTrue("no deberia calibrar con la mano moviendose", !done)
    }
}
