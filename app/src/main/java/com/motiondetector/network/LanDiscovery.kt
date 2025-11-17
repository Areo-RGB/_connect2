package com.motiondetector.network

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

@Serializable
data class LanDiscoveryPayload(
    val sessionCode: String,
    val hostIp: String,
    val lanPort: Int
)

class LanDiscoveryBroadcaster(
    private val lanInfoProvider: LanInfoProvider,
    private val discoveryPort: Int = DEFAULT_DISCOVERY_PORT,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    private var broadcastJob: Job? = null

    fun start(payload: LanDiscoveryPayload) {
        stop()
        broadcastJob = scope.launch {
            val socket = DatagramSocket().apply { broadcast = true }
            val message = Json.encodeToString(payload).toByteArray()
            val broadcastAddr = lanInfoProvider.getBroadcastAddress()
            Log.d(TAG, "Broadcasting discovery packets to: ${broadcastAddr.hostAddress}")
            val packet = DatagramPacket(
                message,
                message.size,
                broadcastAddr,
                discoveryPort
            )
            try {
                while (isActive) {
                    socket.send(packet)
                    delay(BROADCAST_INTERVAL_MS)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to broadcast LAN discovery payload", e)
            } finally {
                socket.close()
            }
        }
    }

    fun stop() {
        broadcastJob?.cancel()
        broadcastJob = null
    }

    companion object {
        private const val TAG = "LanDiscoveryBroadcaster"
        private const val BROADCAST_INTERVAL_MS = 1000L
        const val DEFAULT_DISCOVERY_PORT = 9777
    }
}

class LanDiscoveryListener(
    private val discoveryPort: Int = LanDiscoveryBroadcaster.DEFAULT_DISCOVERY_PORT
) {

    suspend fun listen(timeoutMs: Long = DEFAULT_TIMEOUT_MS): LanDiscoveryPayload? =
        withContext(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(discoveryPort).apply {
                    soTimeout = SOCKET_TIMEOUT_MS.toInt()
                }
                val buffer = ByteArray(BUFFER_SIZE)
                val packet = DatagramPacket(buffer, buffer.size)
                val start = System.currentTimeMillis()
                while (System.currentTimeMillis() - start < timeoutMs) {
                    try {
                        socket.receive(packet)
                        val payloadJson = String(packet.data, 0, packet.length)
                        return@withContext Json.decodeFromString<LanDiscoveryPayload>(payloadJson)
                    } catch (timeout: SocketTimeoutException) {
                        continue
                    }
                }
                null
            } catch (e: Exception) {
                Log.e(TAG, "Failed to listen for LAN discovery payload", e)
                null
            } finally {
                socket?.close()
            }
        }

    companion object {
        private const val TAG = "LanDiscoveryListener"
        private const val BUFFER_SIZE = 1024
        private const val SOCKET_TIMEOUT_MS = 500L
        private const val DEFAULT_TIMEOUT_MS = 7000L
    }
}
