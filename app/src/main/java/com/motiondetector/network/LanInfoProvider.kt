package com.motiondetector.network

import android.content.Context
import android.net.wifi.WifiManager
import android.text.format.Formatter
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

class LanInfoProvider(private val context: Context) {

    @Suppress("DEPRECATION")
    fun getLocalIpAddress(): String? {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiIp = wifiManager?.connectionInfo?.ipAddress
        if (wifiIp != null && wifiIp != 0) {
            val formattedIp = Formatter.formatIpAddress(wifiIp)
            if (formattedIp != "0.0.0.0") {
                return formattedIp
            }
        }

        return try {
            val networkInterfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            networkInterfaces
                .asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { ni -> ni.inetAddresses.asSequence() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }

    fun getBroadcastAddress(): InetAddress {
        try {
            val ipAddress = getLocalIpAddress()
            if (ipAddress != null) {
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (ia in ni.interfaceAddresses) {
                        // Check if this interface's address matches our IP
                        if (ia.address?.hostAddress == ipAddress && ia.broadcast != null) {
                            Log.d("LanInfoProvider", "Found broadcast address ${ia.broadcast.hostAddress} for interface ${ni.displayName}")
                            return ia.broadcast
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("LanInfoProvider", "Failed to get broadcast address, falling back.", e)
        }
        
        Log.w("LanInfoProvider", "Could not determine subnet-specific broadcast address, using 255.255.255.255")
        return InetAddress.getByName("255.255.255.255")
    }
}
