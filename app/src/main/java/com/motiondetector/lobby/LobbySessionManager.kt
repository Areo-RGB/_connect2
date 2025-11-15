package com.motiondetector.lobby

import com.motiondetector.lobby.TimingEventType

object LobbySessionManager {

    interface TimingController {
        val deviceId: String
        fun currentRole(): DeviceRole?
        fun isHost(): Boolean
        fun requestTimingEvent(eventType: TimingEventType)
    }

    interface TimingEventListener {
        fun onTimingEvent(event: TimingEventPayload)
    }

    @Volatile
    var timingController: TimingController? = null
    @Volatile
    var timingEventListener: TimingEventListener? = null

    fun currentRole(): DeviceRole? = timingController?.currentRole()

    fun requestTimingEvent(eventType: TimingEventType) {
        timingController?.requestTimingEvent(eventType)
    }

    fun emitTimingEvent(event: TimingEventPayload) {
        timingEventListener?.onTimingEvent(event)
    }
}

