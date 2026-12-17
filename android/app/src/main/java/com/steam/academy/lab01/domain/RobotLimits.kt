package com.steam.academy.lab01.domain

object RobotLimits {
    const val V_MIN = -0.30
    const val V_MAX = 0.30
    const val W_MIN = -3.0
    const val W_MAX = 3.0

    fun clampV(v: Double): Double {
        return v.coerceIn(V_MIN, V_MAX)
    }

    fun clampW(w: Double): Double {
        return w.coerceIn(W_MIN, W_MAX)
    }
}
