package com.steam.academy.lab01.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class RobotLimitsTest {

    @Test
    fun testClampingLimits() {
        assertEquals(0.30, RobotLimits.clampV(0.5), 0.0001)
        assertEquals(-0.30, RobotLimits.clampV(-0.5), 0.0001)
        assertEquals(0.15, RobotLimits.clampV(0.15), 0.0001)

        assertEquals(-3.0, RobotLimits.clampW(-4.0), 0.0001)
        assertEquals(3.0, RobotLimits.clampW(4.0), 0.0001)
        assertEquals(1.5, RobotLimits.clampW(1.5), 0.0001)
    }
}
