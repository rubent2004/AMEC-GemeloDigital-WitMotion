package com.steam.academy.lab01.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Ipv4ValidatorTest {

    @Test
    fun testValidPrivateIps() {
        val validIps = listOf("192.168.1.50", "10.0.0.1", "172.16.5.4")
        for (ip in validIps) {
            val result = Ipv4Validator.validate(ip)
            assertTrue("Expected valid for $ip", result.isValid)
            assertTrue("Expected private for $ip", result.isPrivate)
            assertNull("Expected no error for $ip", result.errorMessage)
            assertNull("Expected no warning for $ip", result.warningMessage)
        }
    }

    @Test
    fun testInvalidIps() {
        val invalidIps = listOf(
            "",
            "192.168.1",
            "192.168.1.256",
            "192.168.01.5",
            "192.168.1.5:81",
            "ws://192.168.1.5",
            " 192.168.1.5",
            "0.0.0.0",
            "255.255.255.255"
        )
        for (ip in invalidIps) {
            val result = Ipv4Validator.validate(ip)
            assertFalse("Expected invalid for '$ip'", result.isValid)
            assertNotNull("Expected error message for '$ip'", result.errorMessage)
        }
    }

    @Test
    fun testValidNonPrivateIp() {
        val result = Ipv4Validator.validate("8.8.8.8")
        assertTrue("8.8.8.8 should be valid IPv4", result.isValid)
        assertFalse("8.8.8.8 should not be private", result.isPrivate)
        assertEquals("Esta IP no parece de una red local", result.warningMessage)
        assertNull(result.errorMessage)
    }
}
