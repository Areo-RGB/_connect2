package com.motiondetector.lobby

import com.motiondetector.R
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
enum class DeviceRole(val markerLabel: String?, val displayNameRes: Int) {
    START("start", R.string.role_start),
    SPLIT_1("split-1", R.string.role_split_1),
    SPLIT_2("split-2", R.string.role_split_2),
    SPLIT_3("split-3", R.string.role_split_3),
    SPLIT_4("split-4", R.string.role_split_4),
    SPLIT_5("split-5", R.string.role_split_5),
    FINISH("finish", R.string.role_finish);

    fun isSplitRole(): Boolean = markerLabel?.startsWith("split") == true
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
    LAN_ONLY,
    SUPABASE_ONLY;

    fun usesLan(): Boolean = this == LAN_ONLY
    fun usesSupabase(): Boolean = this == SUPABASE_ONLY
}

data class ParticipantState(
    val deviceId: String,
    val deviceName: String? = null,
    val role: DeviceRole? = null,
    val distanceMeters: Float? = null,
    val lanReady: Boolean = false
)

@Serializable
data class RoleAssignmentPayload(
    val deviceId: String,
    val role: DeviceRole? = null,
    val distanceMeters: Float? = null
)

@Serializable
data class TimingEventPayload(
    val deviceId: String,
    val role: DeviceRole? = null,
    val eventType: TimingEventType,
    val timestamp: Long,
    val transport: TimingTransport,
    val markerLabel: String? = null,
    val distanceMeters: Float? = null,
    val speedMetersPerSecond: Float? = null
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
    val localTimestamp: Long,
    val markerLabel: String? = null
)

@Serializable
data class DetectionControlPayload(
    val active: Boolean
)

@Serializable
data class LanHelloPayload(
    val deviceId: String,
    val nickname: String? = null
)

fun DeviceRole.displayNameRes(): Int = displayNameRes

