package com.steam.academy.lab01.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ExperimentalOkHttpApi
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalOkHttpApi::class)
class RobotConnectionRepositoryTest {

    private lateinit var server: MockWebServer
    private val incomingMessages = LinkedBlockingQueue<String>()
    private var serverWebSocket: WebSocket? = null
    private var repository: RobotConnectionRepository? = null
    private var testClient: OkHttpClient? = null

    private fun newRepo(): RobotConnectionRepository {
        val c = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        testClient = c
        return RobotConnectionRepository(client = c).also { repository = it }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        incomingMessages.clear()
        serverWebSocket = null
        repository = null

        val response = MockResponse.Builder()
            .webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                    serverWebSocket = webSocket
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    incomingMessages.add(text)
                }
            })
            .build()

        server.enqueue(response)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After
    fun tearDown() {
        runCatching { repository?.close() }
        repository = null
        runCatching { serverWebSocket?.cancel() }
        serverWebSocket = null
        runCatching { testClient?.connectionPool?.evictAll() }
        runCatching { testClient?.dispatcher?.executorService?.shutdownNow() }
        testClient = null
        runCatching { server.close() }
    }

    @Test
    fun testTwinMessageSentFirstOnConnection() = runBlocking {
        val esp32Ip = "127.0.0.1:${server.port}"
        val repo = newRepo()

        repo.connect(esp32Ip, "192.168.1.20")

        val firstMessage = incomingMessages.poll(3, TimeUnit.SECONDS)
        assertNotNull("Expected twin message to be received by server", firstMessage)
        assertEquals("""{"cmd":"twin","ip":"192.168.1.20","port":5005}""", firstMessage)

        repo.disconnect()
    }

    @Test
    fun testStateParsingAndErrorHandling() = runBlocking {
        val esp32Ip = "127.0.0.1:${server.port}"
        val repo = newRepo()

        repo.connect(esp32Ip, "192.168.1.20")
        val firstMessage = incomingMessages.poll(3, TimeUnit.SECONDS)
        assertNotNull(firstMessage)

        var ws: WebSocket? = null
        for (i in 0..20) {
            ws = serverWebSocket
            if (ws != null) break
            delay(50)
        }
        assertNotNull("Server webSocket should be initialized", ws)

        ws!!.send("""{"type":"state","v":0.15,"w":0,"wL":4.545455,"wR":4.545455,"twin":"","wd":true,"t_ms":123456}""")

        var state: RobotStatus? = null
        for (i in 0..20) {
            state = repo.lastState.value
            if (state != null) break
            delay(50)
        }
        assertNotNull(state)
        assertEquals(0.15, state!!.v!!, 0.001)
        assertEquals(0.0, state.w!!, 0.001)
        assertEquals("", state.twin)
        assertEquals(true, state.wd)
        assertEquals(123456L, state.tMs)

        ws.send("""{"type":"state","v":0.15,"w":0,"wL":4.5,"wR":4.5,"twin":"192.168.1.20:5005","wd":false,"t_ms":100,"x":1}""")
        delay(100)
        val stateExtra = repo.lastState.value
        assertNotNull(stateExtra)
        assertEquals("1", stateExtra!!.extraFields["x"])

        ws.send("""{"type":"error","msg":"falta cmd"}""")
        val errorMsg = repo.errorMessageFlow.first()
        assertEquals("El robot rechazó la orden: falta cmd", errorMsg)

        ws.send("hola")
        delay(100)
        val unrecognizedState = repo.lastState.value
        assertNotNull(unrecognizedState)
        assertEquals("unrecognized", unrecognizedState!!.type)
        assertEquals("hola", unrecognizedState.rawText)

        repo.disconnect()
    }

    @Test
    fun testPeriodicMoveMessagesAndStopOnRelease() = runBlocking {
        val esp32Ip = "127.0.0.1:${server.port}"
        val repo = newRepo()

        repo.connect(esp32Ip, "192.168.1.20")
        val twinMsg = incomingMessages.poll(3, TimeUnit.SECONDS)
        assertNotNull(twinMsg)

        // Presionar un botón habilita los `move`; sin esto el repositorio los bloquea.
        repo.allowMoves()

        repo.sendMove(0.15, 0.0)
        delay(100)
        repo.sendMove(0.15, 0.0)
        delay(100)
        repo.sendMove(0.15, 0.0)
        delay(100)
        repo.sendMove(0.15, 0.0)
        repo.sendStop()

        val messages = mutableListOf<String>()
        while (true) {
            val msg = incomingMessages.poll(200, TimeUnit.MILLISECONDS) ?: break
            messages.add(msg)
        }

        assertTrue("Expected 3-5 move messages, got ${messages.size}", messages.size in 4..6)
        assertTrue("Last message should be stop", messages.last() == """{"cmd":"stop"}""")

        repo.disconnect()
    }

    /**
     * El `stop` tiene la última palabra: después de soltar el botón, una trama `move`
     * rezagada del ciclo (que corre en otro hilo) no puede volver a mover el robot.
     */
    @Test
    fun testStopBlocksLateMoveFrames() = runBlocking {
        val esp32Ip = "127.0.0.1:${server.port}"
        val repo = newRepo()

        repo.connect(esp32Ip, "192.168.1.20")
        assertNotNull(incomingMessages.poll(3, TimeUnit.SECONDS))

        repo.allowMoves()
        assertTrue("El move debería salir con el botón presionado", repo.sendMove(0.15, 0.0))

        repo.sendStop()
        assertFalse("Un move posterior al stop no debe enviarse", repo.sendMove(0.15, 0.0))

        val messages = mutableListOf<String>()
        while (true) {
            val msg = incomingMessages.poll(200, TimeUnit.MILLISECONDS) ?: break
            messages.add(msg)
        }
        assertEquals(listOf("""{"cmd":"move","v":0.15,"w":0.0}""", """{"cmd":"stop"}"""), messages)

        repo.disconnect()
    }
}
