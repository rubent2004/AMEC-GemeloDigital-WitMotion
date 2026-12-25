package com.steam.academy.lab01.wear.gesture

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Orientacion del reloj como cuaternion, a 50 Hz.
 *
 * Se prefiere GAME_ROTATION_VECTOR (giroscopio + acelerometro, SIN magnetometro).
 * Es deliberado: el robot lleva motores de corriente continua y un L298N, que
 * crean campos magneticos; con el magnetometro metido en la fusion, el "frente"
 * se iria cada vez que los motores arrancan. Sin él, el rumbo deriva despacio,
 * y eso se compensa recalibrando el neutro.
 */
class OrientationSource(context: Context) {

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val sensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    val isAvailable: Boolean get() = sensor != null

    val usesMagnetometer: Boolean
        get() = sensor?.type == Sensor.TYPE_ROTATION_VECTOR

    fun orientation(): Flow<Quat> = callbackFlow {
        val s = sensor
        if (s == null) {
            close()
            return@callbackFlow
        }
        val values = FloatArray(4)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getQuaternionFromVector(values, event.values)
                // getQuaternionFromVector devuelve [w, x, y, z].
                trySend(
                    Quat(
                        values[0].toDouble(),
                        values[1].toDouble(),
                        values[2].toDouble(),
                        values[3].toDouble(),
                    )
                )
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        // 20 ms = 50 Hz: el doble del ritmo al que mandamos ordenes (100 ms).
        sensorManager.registerListener(listener, s, 20_000)
        awaitClose { sensorManager.unregisterListener(listener) }
    }
}
