package com.motiondetector.lobby

import com.motiondetector.lobby.TimingEventType

object LobbySessionManager {

    interface TimingController {
        val deviceId: String
        fun currentRole(): DeviceRole?
        fun isHost(): Boolean
        fun requestTimingEvent(eventType: TimingEventType)
    }

    @Volatile
    var timingController: TimingController? = null

    fun currentRole(): DeviceRole? = timingController?.currentRole()

    fun requestTimingEvent(eventType: TimingEventType) {
        timingController?.requestTimingEvent(eventType)
    }
}

