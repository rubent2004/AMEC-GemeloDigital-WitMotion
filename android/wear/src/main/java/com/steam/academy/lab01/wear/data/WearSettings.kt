package com.steam.academy.lab01.wear.data

import android.content.Context
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.steam.academy.lab01.wear.gesture.HandAxes
import com.steam.academy.lab01.wear.gesture.Quat
import com.steam.academy.lab01.wear.gesture.V3
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "amec_wear")

/**
 * Calibracion guardada, para no recalibrar en cada arranque.
 *
 * Aqui NO hay IP: el reloj no habla con el ESP32 ni sabe que existe una red.
 * Todo sale por Bluetooth hacia la app del telefono (ver PhoneLink).
 */
class WearSettings(private val context: Context) {

    private object Keys {
        val HAS_CAL = booleanPreferencesKey("has_cal")
        val NW = doublePreferencesKey("n_w"); val NX = doublePreferencesKey("n_x")
        val NY = doublePreferencesKey("n_y"); val NZ = doublePreferencesKey("n_z")
        val FX = doublePreferencesKey("f_x"); val FY = doublePreferencesKey("f_y"); val FZ = doublePreferencesKey("f_z")
        val WX = doublePreferencesKey("w_x"); val WY = doublePreferencesKey("w_y"); val WZ = doublePreferencesKey("w_z")
        val PX = doublePreferencesKey("p_x"); val PY = doublePreferencesKey("p_y"); val PZ = doublePreferencesKey("p_z")
        val LEARNED = booleanPreferencesKey("axes_learned")
    }

    val calibration: Flow<Pair<Quat, HandAxes>?> = context.dataStore.data.map { p ->
        if (p[Keys.HAS_CAL] != true) return@map null
        val neutral = Quat(p[Keys.NW] ?: 1.0, p[Keys.NX] ?: 0.0, p[Keys.NY] ?: 0.0, p[Keys.NZ] ?: 0.0)
        val axes = HandAxes(
            forwardAxis = V3(p[Keys.FX] ?: 1.0, p[Keys.FY] ?: 0.0, p[Keys.FZ] ?: 0.0),
            wristAxis = V3(p[Keys.WX] ?: 0.0, p[Keys.WY] ?: 1.0, p[Keys.WZ] ?: 0.0),
            pointAxis = V3(p[Keys.PX] ?: 0.0, p[Keys.PY] ?: 0.0, p[Keys.PZ] ?: 1.0),
            learned = p[Keys.LEARNED] ?: false,
        )
        neutral to axes
    }

    suspend fun saveCalibration(neutral: Quat, axes: HandAxes) {
        context.dataStore.edit { p ->
            p[Keys.HAS_CAL] = true
            p[Keys.NW] = neutral.w; p[Keys.NX] = neutral.x; p[Keys.NY] = neutral.y; p[Keys.NZ] = neutral.z
            p[Keys.FX] = axes.forwardAxis.x; p[Keys.FY] = axes.forwardAxis.y; p[Keys.FZ] = axes.forwardAxis.z
            p[Keys.WX] = axes.wristAxis.x; p[Keys.WY] = axes.wristAxis.y; p[Keys.WZ] = axes.wristAxis.z
            p[Keys.PX] = axes.pointAxis.x; p[Keys.PY] = axes.pointAxis.y; p[Keys.PZ] = axes.pointAxis.z
            p[Keys.LEARNED] = axes.learned
        }
    }
}
