package com.motiondetector.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

class LanSocketClient(
    private val port: Int,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    private var socket: Socket? = null

    suspend fun connect(hostIp: String, onMessage: (String) -> Unit) = withContext(Dispatchers.IO) {
        val target = Socket()
        target.connect(InetSocketAddress(hostIp, port), 5_000)
        socket = target
        scope.launch(Dispatchers.IO) {
            runCatching {
                val reader = target.getInputStream().bufferedReader()
                while (!target.isClosed) {
                    val line = reader.readLine() ?: break
                    onMessage(line)
                }
            }.onFailure { e ->
                android.util.Log.w("LanSocketClient", "Read loop error: ${e.message}")
            }
        }
    }

    suspend fun send(message: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                val writer = socket?.getOutputStream()?.let { BufferedWriter(OutputStreamWriter(it)) } ?: return@withContext
                writer.write(message)
                writer.newLine()
                writer.flush()
            }.onFailure { e ->
                android.util.Log.w("LanSocketClient", "Failed to send message: ${e.message}")
            }
        }
    }

    fun disconnect() {
        scope.launch(Dispatchers.IO) {
            runCatching { socket?.close() }
            socket = null
        }
    }
}



