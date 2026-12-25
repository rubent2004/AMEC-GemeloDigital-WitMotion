package com.steam.academy.lab01.wear.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** Lo que el reloj sabe de la app del telefono. */
sealed interface PhoneState {
    /** Todavia no se ha preguntado. */
    data object Unknown : PhoneState

    /** Ningun nodo declara la capacidad: la app no esta instalada o no se alcanza. */
    data object NotInstalled : PhoneState

    /** Instalada y alcanzable, pero no contesta al ping. */
    data object Asleep : PhoneState

    /**
     * La app contesto. [robotConnected] dice si el telefono tiene enlace con el
     * ESP32; [braceletMode] dice si el robot esta mandado por el brazalete, en
     * cuyo caso ignora los "move" venga de donde venga. [deadzoneDeg] y
     * [limitDeg] vienen del ESP32 y gobiernan los anillos del nivel.
     */
    data class Ready(
        val robotConnected: Boolean,
        val braceletMode: Boolean,
        val deadzoneDeg: Float,
        val limitDeg: Float,
    ) : PhoneState {
        /** Lo unico que de verdad habilita conducir desde el reloj. */
        val canDrive: Boolean get() = robotConnected && !braceletMode
    }
}

/**
 * El lado del reloj del enlace con el telefono.
 *
 * El reloj NO tiene permiso de INTERNET: todo sale por Bluetooth a traves de la
 * Data Layer, que es justo lo que ahorra la bateria que gastaria el Wi-Fi.
 * Quien habla con el ESP32 es el telefono.
 */
class PhoneLink(private val context: Context) {

    private val capabilityClient: CapabilityClient = Wearable.getCapabilityClient(context)
    private val messageClient: MessageClient = Wearable.getMessageClient(context)
    private val channelClient: ChannelClient = Wearable.getChannelClient(context)

    private val _state = MutableStateFlow<PhoneState>(PhoneState.Unknown)
    val state: StateFlow<PhoneState> = _state.asStateFlow()

    private var nodeId: String? = null
    private var channel: ChannelClient.Channel? = null
    private var output: OutputStream? = null

    /** Lo completa onMessageReceived cuando llega el pong. */
    private val pongListener = MessageClient.OnMessageReceivedListener { event ->
        if (event.path == WearProtocol.PATH_PONG) {
            val pong = WearProtocol.decodePong(event.data)
            if (pong != null) {
                _state.value = PhoneState.Ready(
                    robotConnected = pong.robotConnected,
                    braceletMode = pong.braceletMode,
                    deadzoneDeg = pong.deadzoneDeg,
                    limitDeg = pong.limitDeg,
                )
            }
        }
    }

    fun start() {
        messageClient.addListener(pongListener)
    }

    fun stop() {
        messageClient.removeListener(pongListener)
        closeStream()
    }

    /**
     * Dos preguntas distintas, en este orden porque responden cosas distintas:
     * la capacidad dice si la app ESTA (instantaneo, sin ida y vuelta), el ping
     * dice si PUEDE mover el robot (lo unico que de verdad importa).
     */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        val node = findPhoneNode()
        if (node == null) {
            nodeId = null
            _state.value = PhoneState.NotInstalled
            return@withContext
        }
        nodeId = node
        val before = _state.value
        val answered = withTimeoutOrNull(PING_TIMEOUT_MS) {
            sendControl(WearProtocol.PATH_PING)
            // El pong llega por el listener; se espera a que cambie el estado.
            var waited = 0L
            while (_state.value === before && waited < PING_TIMEOUT_MS) {
                kotlinx.coroutines.delay(50)
                waited += 50
            }
            _state.value !== before
        } ?: false
        if (!answered && _state.value !is PhoneState.Ready) {
            _state.value = PhoneState.Asleep
        }
    }

    private fun findPhoneNode(): String? = try {
        val info = Tasks.await(
            capabilityClient.getCapability(
                WearProtocol.CAPABILITY_PHONE,
                CapabilityClient.FILTER_REACHABLE,
            ),
            TASK_TIMEOUT_S, TimeUnit.SECONDS,
        )
        // Preferir un nodo cercano (Bluetooth directo) antes que uno por nube.
        (info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull())?.id
    } catch (e: Exception) {
        Log.w(TAG, "No se pudo consultar la capacidad del telefono", e)
        null
    }

    /**
     * Abre la app del telefono. No existe API para lanzar una app cualquiera
     * desde el reloj: RemoteActivityHelper solo acepta un ACTION_VIEW con
     * CATEGORY_BROWSABLE, asi que la app declara el enlace amec://control.
     */
    suspend fun openPhoneApp(): Boolean = withContext(Dispatchers.IO) {
        try {
            val intent = Intent(Intent.ACTION_VIEW)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setData(Uri.parse(WearProtocol.PHONE_DEEP_LINK))
            RemoteActivityHelper(context).startRemoteActivity(intent, nodeId).get(
                TASK_TIMEOUT_S, TimeUnit.SECONDS,
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo abrir la app del telefono", e)
            false
        }
    }

    // ---- Plano de control: mensajes sueltos, sin cola que los bloquee ----

    suspend fun sendArm() = sendControl(WearProtocol.PATH_ARM)
    suspend fun sendDisarm() = sendControl(WearProtocol.PATH_DISARM)
    suspend fun sendStop() = sendControl(WearProtocol.PATH_STOP)

    private suspend fun sendControl(path: String, payload: ByteArray = ByteArray(0)) =
        withContext(Dispatchers.IO) {
            val id = nodeId ?: return@withContext
            try {
                Tasks.await(messageClient.sendMessage(id, path, payload), TASK_TIMEOUT_S, TimeUnit.SECONDS)
            } catch (e: Exception) {
                Log.w(TAG, "Fallo al enviar $path", e)
            }
        }

    // ---- Plano de datos: un canal para los 20 Hz ----

    suspend fun openStream(): Boolean = withContext(Dispatchers.IO) {
        val id = nodeId ?: return@withContext false
        if (output != null) return@withContext true
        try {
            val ch = Tasks.await(
                channelClient.openChannel(id, WearProtocol.PATH_TILT),
                TASK_TIMEOUT_S, TimeUnit.SECONDS,
            )
            channel = ch
            output = Tasks.await(channelClient.getOutputStream(ch), TASK_TIMEOUT_S, TimeUnit.SECONDS)
            true
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo abrir el canal de inclinacion", e)
            closeStream()
            false
        }
    }

    fun closeStream() {
        try {
            output?.close()
        } catch (_: Exception) {
            // Cerrar un flujo ya roto no aporta nada: lo que importa es soltarlo.
        }
        output = null
        channel?.let { ch ->
            channel = null
            try {
                channelClient.close(ch)
            } catch (_: Exception) {
                // Idem.
            }
        }
    }

    /**
     * Devuelve false si el canal se rompio, para que quien conduce lo trate
     * como fuente perdida en vez de seguir creyendo que manda ordenes.
     */
    fun sendTilt(seq: Int, tMs: Long, forward: Float, wrist: Float, point: Float): Boolean {
        val out = output ?: return false
        return try {
            out.write(WearProtocol.encodeTilt(seq, tMs, forward, wrist, point))
            out.flush()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Canal de inclinacion roto", e)
            closeStream()
            false
        }
    }

    private companion object {
        const val TAG = "PhoneLink"
        const val PING_TIMEOUT_MS = 2_000L
        const val TASK_TIMEOUT_S = 5L
    }
}
