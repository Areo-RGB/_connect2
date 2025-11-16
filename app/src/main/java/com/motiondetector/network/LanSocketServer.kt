package com.motiondetector.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class LanSocketServer(
    private val port: Int,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    private var serverSocket: ServerSocket? = null
    private val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())
    private val socketWriters = ConcurrentHashMap<Socket, BufferedWriter>()

    private val _clientCount = MutableStateFlow(0)
    val clientCount: StateFlow<Int> = _clientCount.asStateFlow()

    fun start(onMessage: (String) -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) {
                serverSocket = ServerSocket(port)
                while (true) {
                    val client = try {
                        serverSocket?.accept()
                    } catch (_: Exception) {
                        null
                    } ?: break

                    // Enable TCP_NODELAY for low latency
                    client.tcpNoDelay = true

                    // Create reusable writer with 8KB buffer
                    val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream()), 8192)
                    socketWriters[client] = writer

                    sockets.add(client)
                    _clientCount.value = sockets.size
                    launch { readSocket(client, onMessage) }
                }
            }
        }
    }

    fun broadcast(message: String) {
        scope.launch(Dispatchers.IO) {
            // Parallel async broadcast - don't let slow clients block others
            sockets.toList().map { socket ->
                async {
                    try {
                        val writer = socketWriters[socket] ?: return@async
                        synchronized(writer) {
                            writer.write(message)
                            writer.newLine()
                            writer.flush()
                        }
                    } catch (_: Exception) {
                        sockets.remove(socket)
                        socketWriters.remove(socket)
                        _clientCount.value = sockets.size
                    }
                }
            }.awaitAll()
        }
    }

    fun stop() {
        scope.launch(Dispatchers.IO) {
            sockets.forEach {
                runCatching {
                    socketWriters[it]?.close()
                    it.close()
                }
            }
            sockets.clear()
            socketWriters.clear()
            _clientCount.value = 0
            runCatching { serverSocket?.close() }
            serverSocket = null
        }
    }

    private suspend fun readSocket(socket: Socket, onMessage: (String) -> Unit) {
        withContext(Dispatchers.IO) {
            runCatching {
                socket.getInputStream().bufferedReader().useLines { lines ->
                    lines.forEach { onMessage(it) }
                }
            }
            sockets.remove(socket)
            socketWriters.remove(socket)
            _clientCount.value = sockets.size
        }
    }
}

