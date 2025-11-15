package com.motiondetector.lobby

import com.motiondetector.lobby.TimingEventType

object LobbySessionManager {

    interface TimingController {
        val deviceId: String
        fun currentRole(): DeviceRole?
        fun isHost(): Boolean
        fun requestTimingEvent(eventType: TimingEventType, markerLabel: String? = null)
        fun requestDetectionState(active: Boolean)
    }

    interface TimingEventListener {
        fun onTimingEvent(event: TimingEventPayload)
    }

    interface DetectionStateListener {
        fun onDetectionStateChanged(active: Boolean)
    }

    @Volatile
    var timingController: TimingController? = null
    @Volatile
    var timingEventListener: TimingEventListener? = null
    @Volatile
    var detectionStateListener: DetectionStateListener? = null

    fun currentRole(): DeviceRole? = timingController?.currentRole()

    fun requestTimingEvent(eventType: TimingEventType, markerLabel: String? = null) {
        timingController?.requestTimingEvent(eventType, markerLabel)
    }

    fun emitTimingEvent(event: TimingEventPayload) {
        timingEventListener?.onTimingEvent(event)
    }

    fun requestDetectionState(active: Boolean) {
        timingController?.requestDetectionState(active)
    }

    fun emitDetectionState(active: Boolean) {
        detectionStateListener?.onDetectionStateChanged(active)
    }
}

