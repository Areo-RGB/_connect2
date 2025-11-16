package com.motiondetector.network

import android.content.Context
import android.net.wifi.WifiManager
import android.text.format.Formatter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

class LanInfoProvider(private val context: Context) {

    @Suppress("DEPRECATION")
    fun getLocalIpAddress(): String? {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiIp = wifiManager?.connectionInfo?.ipAddress
        if (wifiIp != null && wifiIp != 0) {
            return Formatter.formatIpAddress(wifiIp)
        }

        return try {
            val networkInterfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            networkInterfaces
                .asSequence()
                .flatMap { ni -> ni.inetAddresses.asSequence() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }
}



