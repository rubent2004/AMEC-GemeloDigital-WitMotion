package com.steam.academy.lab01.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class RobotStatus(
    val type: String,
    val v: Double? = null,
    val w: Double? = null,
    val wL: Double? = null,
    val wR: Double? = null,
    val twin: String? = null,
    val wd: Boolean? = null,
    val tMs: Long? = null,
    // WitMotion bracelet & calibration telemetry
    val imuConnected: Boolean = false,
    val imuCalibrated: Boolean = false,
    val blocked: Boolean = false,
    val braceletMode: Boolean = true,
    val calMsg: String = "",
    val step: Int = 0,
    val holdMs: Long = 0L,
    val holdNeed: Long = 1000L,
    val relMag: Double = 0.0,
    val gmin: Double = 25.0,
    val guided: Boolean = false,
    val learned: Boolean = false,
    val dz: Double = 15.0,
    val lim: Double = 40.0,
    val vmax: Double = 0.20,
    val wmax: Double = 1.20,
    // Wi-Fi telemetry from ESP32
    val rssi: Int = 0,
    val ssid: String = "",
    val espIp: String = "",
    // Raw Euler angles & projected hand gestures
    val roll: Double? = null,
    val pitch: Double? = null,
    val yaw: Double? = null,
    val gAvance: Double = 0.0,
    val gMuneca: Double = 0.0,
    val gApuntar: Double = 0.0,
    // Fallback / diagnostics
    val extraFields: Map<String, String> = emptyMap(),
    val errorMessage: String? = null,
    val rawText: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val frameCount: Long = 0
) {
    val isTwinUnicast: Boolean
        get() = !twin.isNullOrBlank() && !twin.startsWith("broadcast")

    val wifiBars: Int
        get() = when {
            rssi == 0 -> 0
            rssi > -55 -> 4
            rssi > -65 -> 3
            rssi > -75 -> 2
            else -> 1
        }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private val knownKeys = setOf(
            "type", "v", "w", "wL", "wR", "twin", "wd", "t_ms",
            "imuConnected", "imuCalibrated", "blocked", "braceletMode",
            "calMsg", "step", "holdMs", "holdNeed", "relMag", "gmin",
            "guided", "learned", "dz", "lim", "vmax", "wmax",
            "rssi", "ssid", "ip", "roll", "pitch", "yaw",
            "gAvance", "gMuneca", "gApuntar"
        )

        fun parse(text: String, currentFrameCount: Long): RobotStatus {
            try {
                val element = json.parseToJsonElement(text)
                if (element !is JsonObject) {
                    return RobotStatus(
                        type = "unrecognized",
                        rawText = text,
                        frameCount = currentFrameCount
                    )
                }
                val obj = element.jsonObject
                val type = obj["type"]?.jsonPrimitive?.content ?: return RobotStatus(
                    type = "unrecognized",
                    rawText = text,
                    frameCount = currentFrameCount
                )

                return when (type) {
                    "state" -> {
                        val extras = mutableMapOf<String, String>()
                        for ((key, value) in obj) {
                            if (key !in knownKeys) {
                                val strVal = try {
                                    value.jsonPrimitive.content
                                } catch (e: Exception) {
                                    value.toString()
                                }
                                extras[key] = strVal
                            }
                        }
                        RobotStatus(
                            type = "state",
                            v = obj["v"]?.jsonPrimitive?.doubleOrNull,
                            w = obj["w"]?.jsonPrimitive?.doubleOrNull,
                            wL = obj["wL"]?.jsonPrimitive?.doubleOrNull,
                            wR = obj["wR"]?.jsonPrimitive?.doubleOrNull,
                            twin = obj["twin"]?.jsonPrimitive?.content,
                            wd = obj["wd"]?.jsonPrimitive?.booleanOrNull,
                            tMs = obj["t_ms"]?.jsonPrimitive?.longOrNull,
                            imuConnected = obj["imuConnected"]?.jsonPrimitive?.booleanOrNull ?: false,
                            imuCalibrated = obj["imuCalibrated"]?.jsonPrimitive?.booleanOrNull ?: false,
                            blocked = obj["blocked"]?.jsonPrimitive?.booleanOrNull ?: false,
                            braceletMode = obj["braceletMode"]?.jsonPrimitive?.booleanOrNull ?: true,
                            calMsg = obj["calMsg"]?.jsonPrimitive?.content ?: "",
                            step = obj["step"]?.jsonPrimitive?.intOrNull ?: 0,
                            holdMs = obj["holdMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                            holdNeed = obj["holdNeed"]?.jsonPrimitive?.longOrNull ?: 1000L,
                            relMag = obj["relMag"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                            gmin = obj["gmin"]?.jsonPrimitive?.doubleOrNull ?: 25.0,
                            guided = obj["guided"]?.jsonPrimitive?.booleanOrNull ?: false,
                            learned = obj["learned"]?.jsonPrimitive?.booleanOrNull ?: false,
                            dz = obj["dz"]?.jsonPrimitive?.doubleOrNull ?: 15.0,
                            lim = obj["lim"]?.jsonPrimitive?.doubleOrNull ?: 40.0,
                            vmax = obj["vmax"]?.jsonPrimitive?.doubleOrNull ?: 0.20,
                            wmax = obj["wmax"]?.jsonPrimitive?.doubleOrNull ?: 1.20,
                            rssi = obj["rssi"]?.jsonPrimitive?.intOrNull ?: 0,
                            ssid = obj["ssid"]?.jsonPrimitive?.content ?: "",
                            espIp = obj["ip"]?.jsonPrimitive?.content ?: "",
                            roll = obj["roll"]?.jsonPrimitive?.doubleOrNull,
                            pitch = obj["pitch"]?.jsonPrimitive?.doubleOrNull,
                            yaw = obj["yaw"]?.jsonPrimitive?.doubleOrNull,
                            gAvance = obj["gAvance"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                            gMuneca = obj["gMuneca"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                            gApuntar = obj["gApuntar"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                            extraFields = extras,
                            frameCount = currentFrameCount
                        )
                    }
                    "error" -> {
                        val msg = obj["msg"]?.jsonPrimitive?.content ?: "Error desconocido"
                        RobotStatus(
                            type = "error",
                            errorMessage = msg,
                            frameCount = currentFrameCount
                        )
                    }
                    else -> {
                        RobotStatus(
                            type = "unrecognized",
                            rawText = text,
                            frameCount = currentFrameCount
                        )
                    }
                }
            } catch (e: Exception) {
                return RobotStatus(
                    type = "unrecognized",
                    rawText = text,
                    frameCount = currentFrameCount
                )
            }
        }
    }
}
