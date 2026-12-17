package com.steam.academy.lab01.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "robot_settings")

class SettingsRepository(private val context: Context) {

    companion object {
        val KEY_ESP32_IP = stringPreferencesKey("esp32_ip")
        val KEY_PC_IP = stringPreferencesKey("pc_ip")
        val KEY_V = doublePreferencesKey("linear_v")
        val KEY_W = doublePreferencesKey("angular_w")
        val KEY_RECENT_IPS = stringPreferencesKey("recent_esp32_ips")
        val KEY_USE_JOYSTICK = booleanPreferencesKey("use_joystick")
        val KEY_DARK_THEME = booleanPreferencesKey("dark_theme")
    }

    val esp32IpFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_ESP32_IP] ?: ""
    }

    val pcIpFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_PC_IP] ?: ""
    }

    val vFlow: Flow<Double> = context.dataStore.data.map { preferences ->
        preferences[KEY_V] ?: 0.18
    }

    val wFlow: Flow<Double> = context.dataStore.data.map { preferences ->
        preferences[KEY_W] ?: 1.4
    }

    val recentIpsFlow: Flow<List<String>> = context.dataStore.data.map { preferences ->
        val raw = preferences[KEY_RECENT_IPS] ?: ""
        raw.split(",").map { it.trim() }.filter { it.isNotBlank() }
    }

    val useJoystickFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_USE_JOYSTICK] ?: true
    }

    val darkThemeFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_DARK_THEME] ?: true
    }

    suspend fun saveIpSettings(esp32Ip: String, pcIp: String) {
        val cleanEsp = esp32Ip.trim()
        val cleanPc = pcIp.trim()
        context.dataStore.edit { preferences ->
            preferences[KEY_ESP32_IP] = cleanEsp
            preferences[KEY_PC_IP] = cleanPc
            if (cleanEsp.isNotBlank()) {
                val existing = (preferences[KEY_RECENT_IPS] ?: "")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() && it != cleanEsp }
                preferences[KEY_RECENT_IPS] = (listOf(cleanEsp) + existing).take(5).joinToString(",")
            }
        }
    }

    suspend fun saveEsp32Ip(esp32Ip: String) {
        val cleanEsp = esp32Ip.trim()
        context.dataStore.edit { preferences ->
            preferences[KEY_ESP32_IP] = cleanEsp
            if (cleanEsp.isNotBlank()) {
                val existing = (preferences[KEY_RECENT_IPS] ?: "")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() && it != cleanEsp }
                preferences[KEY_RECENT_IPS] = (listOf(cleanEsp) + existing).take(5).joinToString(",")
            }
        }
    }

    suspend fun savePcIp(pcIp: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_PC_IP] = pcIp.trim()
        }
    }

    suspend fun saveSpeeds(v: Double, w: Double) {
        context.dataStore.edit { preferences ->
            preferences[KEY_V] = v
            preferences[KEY_W] = w
        }
    }

    suspend fun saveUseJoystick(useJoystick: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_USE_JOYSTICK] = useJoystick
        }
    }

    suspend fun saveDarkTheme(darkTheme: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_DARK_THEME] = darkTheme
        }
    }
}
