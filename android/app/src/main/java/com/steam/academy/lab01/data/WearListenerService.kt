package com.steam.academy.lab01.data

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.steam.academy.lab01.AMECApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.util.concurrent.TimeUnit

/**
 * El lado del telefono del enlace con el reloj.
 *
 * El sistema crea este servicio al llegar un mensaje, asi que despierta el
 * proceso de la app sin que el usuario abra nada. Lo que NO puede hacer es
 * conectar el robot por su cuenta: desde Android 12 no se arranca un servicio
 * en primer plano desde segundo plano, y la llegada de un mensaje de Wear no es
 * una excepcion documentada. Por eso el reloj pregunta primero (ping) y, si el
 * telefono no puede mover el robot, le pide al usuario que abra la app.
 */
class WearListenerService : WearableListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var readerJob: Job? = null

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WearProtocol.PATH_PING -> replyPong(event.sourceNodeId)
            WearProtocol.PATH_ARM -> WatchGestureBus.onArmed()
            WearProtocol.PATH_DISARM, WearProtocol.PATH_STOP -> {
                WatchGestureBus.onDisarmed()
                // Parada inmediata, sin esperar al lazo de 100 ms ni al
                // watchdog del ESP32: el reloj ya dijo que suelta el mando.
                repository()?.sendStop()
            }
            else -> Log.d(TAG, "Ruta desconocida: ${event.path}")
        }
    }

    private fun replyPong(nodeId: String) {
        val repo = repository()
        val connected = repo?.connectionState?.value is ConnectionState.Connected
        val status = repo?.lastState?.value
        val payload = WearProtocol.encodePong(
            robotConnected = connected,
            // Sin trama de estado todavia se asume lo peor (modo brazalete),
            // que es ademas como arranca el ESP32.
            braceletMode = status?.braceletMode ?: true,
            deadzoneDeg = (status?.dz ?: 15.0).toFloat(),
            limitDeg = (status?.lim ?: 40.0).toFloat(),
        )
        Wearable.getMessageClient(this)
            .sendMessage(nodeId, WearProtocol.PATH_PONG, payload)
            .addOnFailureListener { Log.w(TAG, "No se pudo contestar el ping", it) }
    }

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        if (channel.path != WearProtocol.PATH_TILT) return
        readerJob?.cancel()
        readerJob = scope.launch {
            val client = Wearable.getChannelClient(applicationContext)
            try {
                val stream = Tasks.await(client.getInputStream(channel), 5, TimeUnit.SECONDS)
                DataInputStream(stream).use { input ->
                    val buffer = ByteArray(WearProtocol.TILT_FRAME_BYTES)
                    // Se vacia el canal lo mas rapido posible y solo se guarda
                    // la ultima trama: ver WatchGestureBus.
                    while (true) {
                        input.readFully(buffer)
                        WearProtocol.decodeTilt(buffer)?.let(WatchGestureBus::onTilt)
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Canal de inclinacion cerrado: ${e.message}")
            } finally {
                WatchGestureBus.onDisarmed()
                repository()?.sendStop()
            }
        }
    }

    override fun onChannelClosed(channel: ChannelClient.Channel, closeReason: Int, appSpecificErrorCode: Int) {
        if (channel.path != WearProtocol.PATH_TILT) return
        readerJob?.cancel()
        readerJob = null
        WatchGestureBus.onDisarmed()
        repository()?.sendStop()
    }

    override fun onDestroy() {
        readerJob?.cancel()
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private fun repository(): RobotConnectionRepository? =
        (application as? AMECApplication)?.container?.robotConnectionRepository

    private companion object {
        const val TAG = "WearListener"
    }
}
