package com.steam.academy.lab01.data

import com.steam.academy.lab01.domain.ProtocolMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class RobotConnectionRepository(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .pingInterval(5, TimeUnit.SECONDS)
        .build()
) {
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _lastState = MutableStateFlow<RobotStatus?>(null)
    val lastState: StateFlow<RobotStatus?> = _lastState.asStateFlow()

    private val _errorMessageFlow = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val errorMessageFlow: SharedFlow<String> = _errorMessageFlow.asSharedFlow()

    private var webSocket: WebSocket? = null
    private var currentEsp32Ip: String = ""
    private var currentPcIp: String = ""
    private var isUserDisconnect: Boolean = false
    private var reconnectJob: Job? = null
    private var reconnectAttempt: Int = 0
    private val frameCounter = AtomicLong(0)

    /** Momento en que se envió el último `move` aceptado por el socket. */
    private val lastMoveSentAtMs = AtomicLong(0L)

    /**
     * Permiso para enviar `move`. Lo abre [allowMoves] (al presionar un botón o tocar el joystick)
     * y lo cierra [sendStop]. Garantiza que `stop` sea siempre la última palabra.
     */
    @Volatile
    private var moveAllowed: Boolean = false

    /** true mientras la conexión llegó a abrirse al menos una vez en este intento. */
    private var hasBeenOpen: Boolean = false

    companion object {
        const val MAX_QUEUE_BYTES = 512L
        const val MOVE_DEADLINE_MS = 300L
    }

    fun connect(esp32Ip: String, pcIp: String = "") {
        if (_connectionState.value is ConnectionState.Connected || _connectionState.value is ConnectionState.Connecting) {
            return
        }
        currentEsp32Ip = esp32Ip.trim()
        currentPcIp = pcIp.trim()
        isUserDisconnect = false
        reconnectAttempt = 0
        hasBeenOpen = false
        moveAllowed = false
        lastMoveSentAtMs.set(0L)
        cancelReconnectJob()

        _connectionState.value = ConnectionState.Connecting
        doConnect()
    }

    private fun doConnect() {
        val url = if (currentEsp32Ip.contains(":")) {
            "ws://$currentEsp32Ip/"
        } else {
            "ws://$currentEsp32Ip:81/"
        }

        val request = try {
            Request.Builder().url(url).build()
        } catch (e: Exception) {
            _connectionState.value = ConnectionState.Error(
                "No se pudo conectar con $currentEsp32Ip:81. Revise la IP, que el teléfono esté en la misma red Wi-Fi que el robot y el permiso de red local"
            )
            return
        }

        webSocket = client.newWebSocket(request, createWebSocketListener())
    }

    private fun createWebSocketListener() = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            this@RobotConnectionRepository.webSocket = webSocket
            _connectionState.value = ConnectionState.Connected
            reconnectAttempt = 0
            hasBeenOpen = true
            lastMoveSentAtMs.set(0L)
            cancelReconnectJob()

            if (currentPcIp.isNotBlank()) {
                val msg = ProtocolMessages.buildTwinMessage(currentPcIp, 5005)
                webSocket.send(msg)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val count = frameCounter.incrementAndGet()
            val status = RobotStatus.parse(text, count)

            if (status.type == "error") {
                status.errorMessage?.let { msg ->
                    _errorMessageFlow.tryEmit("El robot rechazó la orden: $msg")
                }
            } else {
                _lastState.value = status
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            handleDisconnection(null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            handleDisconnection(t)
        }
    }

    private fun handleDisconnection(t: Throwable?) {
        webSocket = null
        moveAllowed = false
        lastMoveSentAtMs.set(0L)
        // Olvidar el ultimo estado. El ESP32 arranca SIEMPRE en modo brazalete
        // (modoBrazalete = true), asi que tras un reinicio suyo -- y grabar el
        // firmware es un reinicio -- la app creeria que sigue en manual, dejaria
        // mandar ordenes y el robot las rechazaria con "move no disponible".
        _lastState.value = null
        if (isUserDisconnect) {
            _connectionState.value = ConnectionState.Disconnected
            return
        }

        if (!hasBeenOpen) {
            _connectionState.value = ConnectionState.Error(
                "No se pudo conectar con $currentEsp32Ip:81. Revise la IP, que el teléfono esté en la misma red Wi-Fi que el robot y el permiso de red local"
            )
            return
        }

        reconnectAttempt++
        val attempt = reconnectAttempt
        _connectionState.value = ConnectionState.Reconnecting(attempt)

        scheduleReconnect(attempt)
    }

    private fun scheduleReconnect(attempt: Int) {
        cancelReconnectJob()
        reconnectJob = repositoryScope.launch {
            val delayMs = when (attempt) {
                1 -> 1000L
                2 -> 2000L
                3 -> 4000L
                4 -> 8000L
                else -> 10000L
            }
            delay(delayMs)
            if (!isUserDisconnect) {
                doConnect()
            }
        }
    }

    fun disconnect() {
        isUserDisconnect = true
        cancelReconnectJob()
        sendStop()
        webSocket?.close(1000, "User disconnect")
        webSocket = null
        _lastState.value = null
        _connectionState.value = ConnectionState.Disconnected
    }

    fun sendTwin(pcIp: String) {
        currentPcIp = pcIp.trim()
        if (currentPcIp.isNotBlank()) {
            val msg = ProtocolMessages.buildTwinMessage(currentPcIp, 5005)
            webSocket?.send(msg)
        }
    }

    fun sendCal(): Boolean {
        val ws = webSocket ?: return false
        return ws.send(ProtocolMessages.buildCalMessage())
    }

    fun sendGestos(): Boolean {
        val ws = webSocket ?: return false
        return ws.send(ProtocolMessages.buildGestosMessage())
    }

    fun sendMode(bracelet: Boolean): Boolean {
        if (bracelet) {
            moveAllowed = false
        }
        val ws = webSocket ?: return false
        return ws.send(ProtocolMessages.buildModeMessage(bracelet))
    }

    fun sendWifi(ssid: String, pass: String): Boolean {
        val ws = webSocket ?: return false
        return ws.send(ProtocolMessages.buildWifiMessage(ssid, pass))
    }

    fun sendMove(v: Double, w: Double): Boolean {
        if (!moveAllowed) return false
        if (_connectionState.value !is ConnectionState.Connected) return false
        val ws = webSocket ?: return false

        val now = System.currentTimeMillis()
        val sinceLastMove = now - lastMoveSentAtMs.get()
        if (ws.queueSize() > MAX_QUEUE_BYTES && sinceLastMove < MOVE_DEADLINE_MS) {
            return false
        }

        val msg = ProtocolMessages.buildMoveMessage(v, w)
        val accepted = ws.send(msg)
        if (accepted) {
            lastMoveSentAtMs.set(now)
        }
        return accepted
    }

    fun allowMoves() {
        moveAllowed = true
    }

    fun sendStop(): Boolean {
        moveAllowed = false
        lastMoveSentAtMs.set(0L)
        val ws = webSocket ?: return false
        return ws.send(ProtocolMessages.buildStopMessage())
    }

    private fun cancelReconnectJob() {
        reconnectJob?.cancel()
        reconnectJob = null
    }

    fun updatePcIpIfConnected(newPcIp: String) {
        val trimmed = newPcIp.trim()
        if (trimmed != currentPcIp) {
            currentPcIp = trimmed
            if (_connectionState.value is ConnectionState.Connected && trimmed.isNotBlank()) {
                sendTwin(trimmed)
            }
        }
    }

    fun close() {
        disconnect()
        repositoryScope.cancel()
    }
}
