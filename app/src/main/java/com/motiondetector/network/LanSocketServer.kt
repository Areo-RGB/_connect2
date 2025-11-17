package com.motiondetector.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

class LanSocketServer(
    private val port: Int,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    private var serverSocket: ServerSocket? = null
    private val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())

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
                    sockets.add(client)
                    _clientCount.value = sockets.size
                    launch { readSocket(client, onMessage) }
                }
            }
        }
    }

    fun broadcast(message: String) {
        scope.launch(Dispatchers.IO) {
            sockets.forEach { socket ->
                try {
                    val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))
                    writer.write(message)
                    writer.newLine()
                    writer.flush()
                } catch (_: Exception) {
                    sockets.remove(socket)
                    _clientCount.value = sockets.size
                }
            }
        }
    }

    fun stop() {
        scope.launch(Dispatchers.IO) {
            sockets.forEach {
                runCatching { it.close() }
            }
            sockets.clear()
            _clientCount.value = 0
            runCatching { serverSocket?.close() }
            serverSocket = null
        }
    }

    private suspend fun readSocket(socket: Socket, onMessage: (String) -> Unit) {
        withContext(Dispatchers.IO) {
            runCatching {
                val reader = socket.getInputStream().bufferedReader()
                while (!socket.isClosed) {
                    val line = reader.readLine() ?: break
                    onMessage(line)
                }
            }.onFailure { e ->
                android.util.Log.w("LanSocketServer", "Read loop error: ${e.message}")
            }
            sockets.remove(socket)
            _clientCount.value = sockets.size
        }
    }
}

