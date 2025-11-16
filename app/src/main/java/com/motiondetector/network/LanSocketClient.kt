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
    private var writer: BufferedWriter? = null
    private val writerLock = Any()

    suspend fun connect(hostIp: String, onMessage: (String) -> Unit) = withContext(Dispatchers.IO) {
        val target = Socket()
        target.tcpNoDelay = true  // Disable Nagle's algorithm for low latency
        target.connect(InetSocketAddress(hostIp, port), 5_000)
        socket = target

        // Create reusable writer with 8KB buffer
        writer = BufferedWriter(OutputStreamWriter(target.getOutputStream()), 8192)

        scope.launch {
            runCatching {
                target.getInputStream().bufferedReader().useLines { lines ->
                    lines.forEach { onMessage(it) }
                }
            }
        }
    }

    suspend fun send(message: String) {
        withContext(Dispatchers.IO) {
            val w = writer ?: return@withContext
            synchronized(writerLock) {
                w.write(message)
                w.newLine()
                w.flush()
            }
        }
    }

    fun disconnect() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                writer?.close()
                socket?.close()
            }
            writer = null
            socket = null
        }
    }
}



