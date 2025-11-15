package com.motiondetector.network

import com.motiondetector.lobby.LaunchDetectorPayload
import com.motiondetector.lobby.TimingEventPayload
import com.motiondetector.lobby.TimingEventRequestPayload
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class LanMessageType {
    TIMING_EVENT,
    LAUNCH_DETECTOR,
    TIMING_REQUEST
}

@Serializable
data class LanEnvelope(
    val type: LanMessageType,
    val timing: TimingEventPayload? = null,
    val launch: LaunchDetectorPayload? = null,
    val timingRequest: TimingEventRequestPayload? = null
)

object LanMessageCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeTimingEvent(payload: TimingEventPayload): String =
        json.encodeToString(LanEnvelope(type = LanMessageType.TIMING_EVENT, timing = payload))

    fun encodeLaunchRequest(payload: LaunchDetectorPayload): String =
        json.encodeToString(LanEnvelope(type = LanMessageType.LAUNCH_DETECTOR, launch = payload))

    fun encodeTimingRequest(payload: TimingEventRequestPayload): String =
        json.encodeToString(LanEnvelope(type = LanMessageType.TIMING_REQUEST, timingRequest = payload))

    fun decode(raw: String): LanEnvelope? =
        runCatching { json.decodeFromString<LanEnvelope>(raw) }.getOrNull()
}

