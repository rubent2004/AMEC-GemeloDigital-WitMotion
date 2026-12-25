package com.steam.academy.lab01.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fija los MISMOS valores de referencia que GestureEngineTest en el modulo del
 * reloj.
 *
 * La curva esta duplicada a proposito (no hay modulo compartido todavia): el
 * reloj la usa para dibujar el nivel de burbuja y el telefono para calcular la
 * orden. Si alguien toca una sola de las dos, falla un test en vez de salir un
 * robot que se mueve distinto de lo que dibuja la pantalla.
 */
class WatchGestureTest {

    private val dz = 15.0
    private val lim = 40.0

    @Test
    fun `dentro de la zona muerta no hay movimiento`() {
        assertEquals(0.0, WatchGesture.normalizedTilt(0.0, dz, lim), 1e-9)
        assertEquals(0.0, WatchGesture.normalizedTilt(14.9, dz, lim), 1e-9)
        assertEquals(0.0, WatchGesture.normalizedTilt(-14.9, dz, lim), 1e-9)
    }

    @Test
    fun `en el limite se llega al maximo y no se pasa`() {
        assertEquals(1.0, WatchGesture.normalizedTilt(40.0, dz, lim), 1e-9)
        assertEquals(1.0, WatchGesture.normalizedTilt(90.0, dz, lim), 1e-9)
        assertEquals(-1.0, WatchGesture.normalizedTilt(-90.0, dz, lim), 1e-9)
    }

    @Test
    fun `la curva es suave al principio por el exponente`() {
        val mid = WatchGesture.normalizedTilt(27.5, dz, lim)
        assertTrue("esperaba < 0,5 pero fue $mid", mid < 0.5)
        assertTrue(mid > 0.3)
    }

    @Test
    fun `frena mas rapido de lo que acelera`() {
        val accel = WatchGesture.smooth(0.0, 1.0)
        val brake = WatchGesture.smooth(1.0, 0.0)
        assertEquals(WatchGesture.SMOOTH_ACCEL, accel, 1e-9)
        assertEquals(1.0 - WatchGesture.SMOOTH_BRAKE, brake, 1e-9)
        assertTrue("frenar debe mover mas que acelerar", (1.0 - brake) > accel)
    }

    @Test
    fun `el giro toma el gesto mas marcado, no la suma`() {
        // Este es el caso que hacia mentir al pad del telefono: dos gestos de
        // 10 grados sumaban 20 y cruzaban la zona muerta de 15, pero la ley de
        // control toma el maximo y 10 grados no mueve el robot.
        assertEquals(10.0, WatchGesture.turnOf(10.0, 10.0), 1e-9)
        assertEquals(0.0, WatchGesture.normalizedTilt(WatchGesture.turnOf(10.0, 10.0), dz, lim), 1e-9)
        // Y se queda con el signo del mas marcado.
        assertEquals(-30.0, WatchGesture.turnOf(12.0, -30.0), 1e-9)
        assertEquals(25.0, WatchGesture.turnOf(25.0, -12.0), 1e-9)
    }

    @Test
    fun `respeta la zona muerta y el limite que manda el ESP32`() {
        // Si el firmware cambia sus constantes, la sensacion debe seguirle:
        // por eso dz y lim son parametros y no constantes locales.
        assertEquals(0.0, WatchGesture.normalizedTilt(19.0, 20.0, 60.0), 1e-9)
        assertEquals(1.0, WatchGesture.normalizedTilt(60.0, 20.0, 60.0), 1e-9)
    }
}
