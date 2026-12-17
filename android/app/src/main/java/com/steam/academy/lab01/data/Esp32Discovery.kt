package com.steam.academy.lab01.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

data class DiscoveredEsp32(
    val name: String,
    val ip: String
)

data class Esp32WifiInfo(
    val currentSsid: String = "",
    val ip: String = "",
    val rssi: Int = 0,
    val customSsid: String = "",
    val knownNetworks: List<String> = emptyList()
)

object Esp32Discovery {
    private const val DISCOVERY_PORT = 5006
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    /**
     * Broadcasts "buscar amec" over UDP :5006 (handled by AMEC_WitMotion.ino)
     * and collects any ESP32 responses within [timeoutMs].
     */
    suspend fun discover(
        networkName: String = "amec",
        timeoutMs: Long = 1600L
    ): List<DiscoveredEsp32> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredEsp32>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 350
            }
            val payload = "buscar $networkName".toByteArray(Charsets.UTF_8)
            val targets = buildSet {
                add(InetAddress.getByName("255.255.255.255"))
                runCatching {
                    val ifaces = NetworkInterface.getNetworkInterfaces()
                    while (ifaces != null && ifaces.hasMoreElements()) {
                        val iface = ifaces.nextElement()
                        if (!iface.isUp || iface.isLoopback) continue
                        iface.interfaceAddresses.forEach { addr ->
                            addr.broadcast?.let { add(it) }
                        }
                    }
                }
            }

            // Send two rounds of probes for Wi-Fi reliability
            repeat(2) { round ->
                for (target in targets) {
                    runCatching {
                        socket.send(DatagramPacket(payload, payload.size, target, DISCOVERY_PORT))
                    }
                }
                val deadline = System.currentTimeMillis() + (if (round == 0) timeoutMs / 2 else timeoutMs / 2)
                val buf = ByteArray(256)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        val ip = packet.address?.hostAddress ?: continue
                        val name = runCatching {
                            json.parseToJsonElement(text).jsonObject["amec"]?.jsonPrimitive?.content
                        }.getOrNull() ?: networkName
                        if (text.contains("amec", ignoreCase = true)) {
                            found[ip] = DiscoveredEsp32(name = name, ip = ip)
                        }
                    } catch (_: SocketTimeoutException) {
                        // continue until deadline
                    }
                }
            }
        } catch (_: Exception) {
            // Network unavailable or permission denied
        } finally {
            runCatching { socket?.close() }
        }
        found.values.toList()
    }

    /**
     * Fetches GET http://<esp32Ip>/api/wifi from the ESP32 to display known Wi-Fi networks.
     */
    suspend fun fetchWifiInfo(esp32Ip: String): Esp32WifiInfo? = withContext(Dispatchers.IO) {
        if (esp32Ip.isBlank()) return@withContext null
        val host = esp32Ip.substringBefore(":")
        val req = Request.Builder().url("http://$host/api/wifi").get().build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val obj = json.parseToJsonElement(body).jsonObject
                val known = obj["known"]?.jsonArray?.mapNotNull {
                    runCatching { it.jsonPrimitive.content }.getOrNull()
                } ?: emptyList()
                Esp32WifiInfo(
                    currentSsid = obj["ssid"]?.jsonPrimitive?.content ?: "",
                    ip = obj["ip"]?.jsonPrimitive?.content ?: "",
                    rssi = obj["rssi"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                    customSsid = obj["customSsid"]?.jsonPrimitive?.content ?: "",
                    knownNetworks = known
                )
            }
        }.getOrNull()
    }
}
