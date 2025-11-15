package com.motiondetector.lobby

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class LobbySession(
    val sessionCode: String,
    val isHost: Boolean,
    val hostLocalIp: String?,
    val lanPort: Int
)

@Serializable
data class LobbyRecord(
    val id: String,
    @SerialName("session_code") val sessionCode: String,
    @SerialName("host_device_id") val hostDeviceId: String,
    @SerialName("host_local_ip") val hostLocalIp: String? = null
)

@Serializable
data class ClientJoinPayload(
    val deviceId: String,
    val localIp: String? = null,
    val nickname: String? = null
)

@Serializable
data class HostOfferPayload(
    val hostDeviceId: String,
    val hostLocalIp: String?,
    val port: Int
)

@Serializable
data class LanReadyPayload(
    val deviceId: String,
    val localIp: String? = null
)

@Serializable
data class StatusMessage(
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
enum class DeviceRole {
    START,
    SPLIT,
    FINISH
}

@Serializable
enum class TimingEventType {
    START,
    SPLIT,
    FINISH
}

@Serializable
enum class TimingTransport {
    LAN,
    SUPABASE
}

@Serializable
enum class SyncMode {
    LAN,
    SUPABASE
}

data class ParticipantState(
    val deviceId: String,
    val role: DeviceRole? = null,
    val lanReady: Boolean = false
)

@Serializable
data class RoleAssignmentPayload(
    val deviceId: String,
    val role: DeviceRole? = null
)

@Serializable
data class TimingEventPayload(
    val deviceId: String,
    val role: DeviceRole? = null,
    val eventType: TimingEventType,
    val timestamp: Long,
    val transport: TimingTransport
)

@Serializable
data class SyncModePayload(
    val mode: SyncMode
)

@Serializable
data class LaunchDetectorPayload(
    val deviceId: String
)

@Serializable
data class TimingEventRequestPayload(
    val deviceId: String,
    val eventType: TimingEventType,
    val localTimestamp: Long
)

@Serializable
data class DetectionControlPayload(
    val active: Boolean
)

