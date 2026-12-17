package com.steam.academy.lab01.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

object ProtocolMessages {
    fun buildTwinMessage(ip: String, port: Int = 5005): String {
        return JsonObject(
            mapOf(
                "cmd" to JsonPrimitive("twin"),
                "ip" to JsonPrimitive(ip),
                "port" to JsonPrimitive(port)
            )
        ).toString()
    }

    fun buildMoveMessage(v: Double, w: Double): String {
        val clampedV = RobotLimits.clampV(v)
        val clampedW = RobotLimits.clampW(w)
        val roundedV = roundTo3Decimals(clampedV)
        val roundedW = roundTo3Decimals(clampedW)

        return JsonObject(
            mapOf(
                "cmd" to JsonPrimitive("move"),
                "v" to JsonPrimitive(roundedV),
                "w" to JsonPrimitive(roundedW)
            )
        ).toString()
    }

    fun buildStopMessage(): String {
        return JsonObject(
            mapOf(
                "cmd" to JsonPrimitive("stop")
            )
        ).toString()
    }

    fun buildCalMessage(): String {
        return JsonObject(
            mapOf(
                "cmd" to JsonPrimitive("cal")
            )
        ).toString()
    }

    fun buildGestosMessage(): String {
        return JsonObject(
            mapOf(
                "cmd" to JsonPrimitive("gestos")
            )
        ).toString()
    }

    fun buildModeMessage(bracelet: Boolean): String {
        return JsonObject(
            mapOf(
                "cmd" to JsonPrimitive("mode"),
                "bracelet" to JsonPrimitive(bracelet)
            )
        ).toString()
    }

    fun buildWifiMessage(ssid: String, pass: String): String {
        return JsonObject(
            mapOf(
                "cmd" to JsonPrimitive("wifi"),
                "ssid" to JsonPrimitive(ssid.trim()),
                "pass" to JsonPrimitive(pass)
            )
        ).toString()
    }

    fun roundTo3Decimals(value: Double): Double {
        if (value == 0.0) return 0.0
        return (value * 1000.0).roundToInt() / 1000.0
    }
}
