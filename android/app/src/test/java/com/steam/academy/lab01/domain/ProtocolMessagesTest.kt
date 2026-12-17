package com.steam.academy.lab01.domain

import com.steam.academy.lab01.data.RobotStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ProtocolMessagesTest {

    @Test
    fun testProtocolMessagesWithSpanishLocale() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("es-ES"))

            val twinMsg = ProtocolMessages.buildTwinMessage("192.168.1.20", 5005)
            assertEquals("""{"cmd":"twin","ip":"192.168.1.20","port":5005}""", twinMsg)

            val forwardMsg = ProtocolMessages.buildMoveMessage(0.15, 0.0)
            assertEquals("""{"cmd":"move","v":0.15,"w":0.0}""", forwardMsg)

            val backwardMsg = ProtocolMessages.buildMoveMessage(-0.15, 0.0)
            assertEquals("""{"cmd":"move","v":-0.15,"w":0.0}""", backwardMsg)

            val leftMsg = ProtocolMessages.buildMoveMessage(0.0, 1.5)
            assertEquals("""{"cmd":"move","v":0.0,"w":1.5}""", leftMsg)

            val rightMsg = ProtocolMessages.buildMoveMessage(0.0, -1.5)
            assertEquals("""{"cmd":"move","v":0.0,"w":-1.5}""", rightMsg)

            assertEquals("""{"cmd":"stop"}""", ProtocolMessages.buildStopMessage())
            assertEquals("""{"cmd":"cal"}""", ProtocolMessages.buildCalMessage())
            assertEquals("""{"cmd":"gestos"}""", ProtocolMessages.buildGestosMessage())
            assertEquals("""{"cmd":"mode","bracelet":false}""", ProtocolMessages.buildModeMessage(false))
            assertEquals("""{"cmd":"mode","bracelet":true}""", ProtocolMessages.buildModeMessage(true))
            assertEquals("""{"cmd":"wifi","ssid":"MiRed","pass":"12345678"}""", ProtocolMessages.buildWifiMessage("MiRed", "12345678"))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun testWitMotionStateParsing() {
        val json = """
            {"type":"state","v":0.12,"w":-0.45,"wL":4.3,"wR":2.9,"twin":"192.168.1.50:5005",
            "wd":false,"imuConnected":true,"imuCalibrated":true,"blocked":false,"braceletMode":false,
            "step":4,"guided":false,"learned":true,"dz":15.0,"lim":40.0,"vmax":0.2,"wmax":1.2,
            "rssi":-58,"ssid":"Lab_WiFi_24G","ip":"192.168.1.42","roll":12.5,"pitch":-8.2,"yaw":45.0,
            "gAvance":22.4,"gMuneca":-10.1,"gApuntar":3.2,"t_ms":98765}
        """.trimIndent()

        val status = RobotStatus.parse(json, 1L)
        assertEquals("state", status.type)
        assertTrue(status.imuConnected)
        assertTrue(status.imuCalibrated)
        assertFalse(status.braceletMode)
        assertTrue(status.isTwinUnicast)
        assertEquals(3, status.wifiBars)
        assertEquals("Lab_WiFi_24G", status.ssid)
        assertEquals("192.168.1.42", status.espIp)
        assertEquals(22.4, status.gAvance, 0.01)
        assertEquals(-10.1, status.gMuneca, 0.01)
    }
}
