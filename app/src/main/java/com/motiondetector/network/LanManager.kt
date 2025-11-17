package com.motiondetector.network

import com.motiondetector.lobby.LobbySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages all LAN-based communication including discovery, server, and client sockets.
 */
class LanManager(
    private val scope: CoroutineScope,
    private val lanInfoProvider: LanInfoProvider
) {
    private var server: LanSocketServer? = null
    private var client: LanSocketClient? = null
    private val discoveryBroadcaster = LanDiscoveryBroadcaster(lanInfoProvider)
    private val discoveryListener = LanDiscoveryListener()

    private val _incomingEnvelopes = MutableSharedFlow<LanEnvelope>()
    val incomingEnvelopes: SharedFlow<LanEnvelope> = _incomingEnvelopes.asSharedFlow()

    private val _serverClientCount = MutableSharedFlow<Int>()
    val serverClientCount: SharedFlow<Int> = _serverClientCount.asSharedFlow()

    fun startServer(port: Int) {
        if (server != null) return
        val newServer = LanSocketServer(port, scope)
        server = newServer
        newServer.start { message -> handleLanMessage(message) }
        scope.launch {
            newServer.clientCount.collect { _serverClientCount.emit(it) }
        }
    }

    fun stopServer() {
        scope.launch {
            server?.stop()
            server = null
            discoveryBroadcaster.stop()
        }
    }

    suspend fun connectToServer(hostIp: String, port: Int): Boolean {
        if (client != null) return true
        val newClient = LanSocketClient(port, scope)
        return try {
            newClient.connect(hostIp) { message -> handleLanMessage(message) }
            client = newClient
            true
        } catch (e: Exception) {
            false
        }
    }

    fun disconnectFromServer() {
        scope.launch {
            client?.disconnect()
            client = null
        }
    }

    fun startDiscoveryBroadcast(session: LobbySession) {
        val hostIp = session.hostLocalIp ?: lanInfoProvider.getLocalIpAddress() ?: return
        discoveryBroadcaster.start(
            LanDiscoveryPayload(
                sessionCode = session.sessionCode,
                hostIp = hostIp,
                lanPort = session.lanPort
            )
        )
    }

    fun stopDiscoveryBroadcast() {
        discoveryBroadcaster.stop()
    }

    suspend fun listenForDiscovery(timeoutMs: Long = 7000L): LanDiscoveryPayload? {
        return discoveryListener.listen(timeoutMs)
    }

    fun sendToServer(message: String) {
        scope.launch { client?.send(message) }
    }

    suspend fun sendToServerSync(message: String) {
        client?.send(message)
    }

    fun broadcastToClients(message: String) {
        server?.broadcast(message)
    }

    fun cleanup() {
        stopServer()
        disconnectFromServer()
    }

    private fun handleLanMessage(message: String) {
        LanMessageCodec.decode(message)?.let { envelope ->
            scope.launch {
                _incomingEnvelopes.emit(envelope)
            }
        }
    }
}