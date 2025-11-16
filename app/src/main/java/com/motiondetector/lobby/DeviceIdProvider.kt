package com.motiondetector.lobby

import android.content.Context
import android.os.Build
import android.provider.Settings

object DeviceIdProvider {
    fun getDeviceId(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown-device"
    
    fun getDeviceName(context: Context): String {
        // Try to get user-friendly device name first
        val deviceName = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        if (!deviceName.isNullOrBlank()) {
            return deviceName
        }
        
        // Fallback to model name
        val model = Build.MODEL
        val manufacturer = Build.MANUFACTURER
        
        return if (model.startsWith(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model"
        }
    }
}



