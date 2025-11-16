package com.motiondetector.lobby

import android.content.Context
import android.provider.Settings

object DeviceIdProvider {
    fun getDeviceId(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown-device"
}



