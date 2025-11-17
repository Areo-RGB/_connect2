package com.motiondetector.lobby

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcast
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

class LobbyRepository(
    private val supabaseClient: SupabaseClient = SupabaseClientProvider.client,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    companion object {
        private const val CHANNEL_PREFIX = "lobby-"
        private const val DEFAULT_LAN_PORT = 9898
    }

    private var realtimeChannel: RealtimeChannel? = null
    private var channelCollectors: MutableList<Job> = mutableListOf()
    private var currentCode: String? = null
    private var currentLobbyId: String? = null
    private var isHostSession = false
    private var selfDeviceId: String? = null
    private var sessionStartTime: Long? = null

    private val participantCache = linkedMapOf<String, ParticipantState>()
    private val _participants = MutableStateFlow<List<ParticipantState>>(emptyList())
    val participants: StateFlow<List<ParticipantState>> = _participants.asStateFlow()

    private val _syncMode = MutableStateFlow(SyncMode.LAN_ONLY)
    val syncMode: StateFlow<SyncMode> = _syncMode.asStateFlow()

    private val _timingEvents =
        MutableSharedFlow<TimingEventPayload>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _timingRequests =
        MutableSharedFlow<TimingEventRequestPayload>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val timingEvents: SharedFlow<TimingEventPayload> = _timingEvents.asSharedFlow()
    val timingRequests: SharedFlow<TimingEventRequestPayload> = _timingRequests.asSharedFlow()

    private val _clientJoins =
        MutableSharedFlow<ClientJoinPayload>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _hostOffers =
        MutableSharedFlow<HostOfferPayload>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _lanReady =
        MutableSharedFlow<LanReadyPayload>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _statusMessages =
        MutableSharedFlow<StatusMessage>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _launchRequests =
        MutableSharedFlow<LaunchDetectorPayload>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _detectionControls =
        MutableSharedFlow<DetectionControlPayload>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val clientJoins: SharedFlow<ClientJoinPayload> = _clientJoins.asSharedFlow()
    val hostOffers: SharedFlow<HostOfferPayload> = _hostOffers.asSharedFlow()
    val lanReady: SharedFlow<LanReadyPayload> = _lanReady.asSharedFlow()
    val statusMessages: SharedFlow<StatusMessage> = _statusMessages.asSharedFlow()
    val launchRequests: SharedFlow<LaunchDetectorPayload> = _launchRequests.asSharedFlow()
    val detectionControls: SharedFlow<DetectionControlPayload> = _detectionControls.asSharedFlow()

    suspend fun createLobby(
        hostDeviceId: String,
        hostDeviceName: String?,
        hostIp: String?,
        lanPort: Int
    ): LobbySession = withContext(Dispatchers.IO) {
        val sessionCode = generateSessionCode()
        val lobbyRecord = supabaseClient.postgrest["lobbies"].insert(
            buildJsonObject {
                put("session_code", sessionCode)
                put("host_device_id", hostDeviceId)
                hostIp?.let { put("host_local_ip", it) }
            }
        ) {
            select()
        }.decodeSingle<LobbyRecord>()

        currentLobbyId = lobbyRecord.id
        selfDeviceId = hostDeviceId
        isHostSession = true

        supabaseClient.postgrest["participants"].upsert(
            buildJsonObject {
                put("lobby_id", lobbyRecord.id)
                put("device_id", hostDeviceId)
                hostIp?.let { put("local_ip", it) }
            }
        ) {
            onConflict = "lobby_id,device_id"
        }

        upsertParticipant(hostDeviceId) { ParticipantState(deviceId = hostDeviceId, deviceName = hostDeviceName, lanReady = true) }
        _syncMode.value = SyncMode.LAN_ONLY

        subscribeToChannel(sessionCode)
        // Auto-assign START role to the host upon lobby creation.
        assignRole(hostDeviceId, DeviceRole.START)
        _statusMessages.emit(StatusMessage("Lobby $sessionCode created. Waiting for clients..."))
        LobbySession(
            sessionCode = sessionCode,
            isHost = true,
            hostLocalIp = hostIp,
            lanPort = lanPort
        )
    }

    suspend fun joinLobby(
        sessionCode: String,
        deviceId: String,
        deviceName: String?,
        localIp: String?
    ): LobbySession = withContext(Dispatchers.IO) {
        val lobbyRecord = supabaseClient.postgrest["lobbies"].select {
            filter {
                filter(column = "session_code", operator = FilterOperator.EQ, value = sessionCode)
            }
        }.decodeSingle<LobbyRecord>()

        currentLobbyId = lobbyRecord.id
        selfDeviceId = deviceId
        isHostSession = false

        supabaseClient.postgrest["participants"].upsert(
            buildJsonObject {
                put("lobby_id", lobbyRecord.id)
                put("device_id", deviceId)
                localIp?.let { put("local_ip", it) }
            }
        ) {
            onConflict = "lobby_id,device_id"
        }

        upsertParticipant(deviceId) { ParticipantState(deviceId = deviceId, deviceName = deviceName, lanReady = false) }

        subscribeToChannel(sessionCode)
        realtimeChannel?.broadcast("client_join", ClientJoinPayload(deviceId = deviceId, localIp = localIp, nickname = deviceName))
        _statusMessages.emit(StatusMessage("Requested to join lobby $sessionCode"))

        LobbySession(
            sessionCode = sessionCode,
            isHost = false,
            hostLocalIp = lobbyRecord.hostLocalIp,
            lanPort = DEFAULT_LAN_PORT
        )
    }

    suspend fun announceHostOffer(hostDeviceId: String, hostIp: String?, port: Int) {
        realtimeChannel?.broadcast(
            event = "lan_offer",
            message = HostOfferPayload(
                hostDeviceId = hostDeviceId,
                hostLocalIp = hostIp,
                port = port
            )
        )
    }

    suspend fun notifyLanReady(deviceId: String, ip: String?) {
        if (realtimeChannel != null) {
            realtimeChannel?.broadcast(
                event = "lan_ready",
                message = LanReadyPayload(deviceId = deviceId, localIp = ip)
            )
        }
        upsertParticipant(deviceId) { current ->
            (current ?: ParticipantState(deviceId = deviceId)).copy(lanReady = true)
        }
    }

    suspend fun pushStatus(message: String) {
        _statusMessages.emit(StatusMessage(message))
    }

    suspend fun assignRole(deviceId: String, role: DeviceRole?, distanceMeters: Float? = null) {
        if (!isHostSession || deviceId.isBlank()) return
        upsertParticipant(deviceId) { current ->
            (current ?: ParticipantState(deviceId = deviceId)).copy(
                role = role,
                distanceMeters = if (role != null && (role.isSplitRole() || role == DeviceRole.FINISH)) distanceMeters else null
            )
        }
        currentLobbyId?.let { lobbyId ->
            supabaseClient.postgrest["participants"].update(buildJsonObject {
                if (role == null) {
                    put("role", JsonNull)
                } else {
                    put("role", role.name)
                }
            }) {
                filter {
                    filter(column = "lobby_id", operator = FilterOperator.EQ, value = lobbyId)
                    filter(column = "device_id", operator = FilterOperator.EQ, value = deviceId)
                }
            }
        }
        realtimeChannel?.broadcast("role_assignment", RoleAssignmentPayload(deviceId, role, distanceMeters))
    }

    fun roleForDevice(deviceId: String): DeviceRole? = participantCache[deviceId]?.role

    suspend fun setSyncMode(mode: SyncMode) {
        if (!isHostSession) return
        if (_syncMode.value == mode) return
        _syncMode.emit(mode)
        realtimeChannel?.broadcast("sync_mode", SyncModePayload(mode))
    }

    suspend fun submitTimingEvent(
        eventType: TimingEventType,
        deviceId: String,
        transport: TimingTransport,
        markerLabel: String? = null
    ): TimingEventPayload {
        val role = roleForDevice(deviceId)
        val resolvedMarker = markerLabel ?: role?.markerLabel
        val currentTime = System.currentTimeMillis()
        
        // Track start time for speed calculation (host only)
        if (isHostSession && eventType == TimingEventType.START) {
            sessionStartTime = currentTime
        }
        
        // Calculate speed for splits and finish (host only) - supports both START→SPLIT→FINISH and START→FINISH
        var speed: Float? = null
        val distance = distanceForRole(role)

        android.util.Log.d("LobbyRepository", "Speed calc - isHostSession: $isHostSession, distance: $distance, sessionStartTime: $sessionStartTime, eventType: $eventType")
        android.util.Log.d("LobbyRepository", "Speed calculation supports: START→SPLIT→FINISH and START→FINISH sequences")

        if (isHostSession && distance != null && sessionStartTime != null &&
            (eventType == TimingEventType.SPLIT || eventType == TimingEventType.FINISH)) {
            val elapsedSeconds = (currentTime - sessionStartTime!!) / 1000f
            android.util.Log.d("LobbyRepository", "Speed calc - elapsedSeconds: $elapsedSeconds")
            if (elapsedSeconds > 0) {
                speed = distance / elapsedSeconds
                android.util.Log.d("LobbyRepository", "Speed calculated: $speed m/s (distance: $distance, time: $elapsedSeconds)")
            } else {
                android.util.Log.w("LobbyRepository", "Speed calc failed - elapsed time <= 0")
            }
        } else {
            android.util.Log.w("LobbyRepository", "Speed calc skipped - conditions not met")
        }
        
        val payload = TimingEventPayload(
            deviceId = deviceId,
            role = role,
            eventType = eventType,
            timestamp = currentTime,
            transport = transport,
            markerLabel = resolvedMarker,
            distanceMeters = distance,
            speedMetersPerSecond = speed
        )
        recordTimingEvent(payload, persist = true)
        if (transport == TimingTransport.SUPABASE) {
            realtimeChannel?.broadcast("timing_event", payload)
        }
        return payload
    }

    suspend fun consumeSupabaseTimingEvent(payload: TimingEventPayload) {
        recordTimingEvent(payload, persist = false)
    }

    suspend fun consumeLanTimingEvent(payload: TimingEventPayload) {
        recordTimingEvent(payload, persist = false)
    }

    suspend fun consumeRoleAssignment(payload: RoleAssignmentPayload) {
        upsertParticipant(payload.deviceId) { current ->
            (current ?: ParticipantState(deviceId = payload.deviceId)).copy(
                role = payload.role,
                distanceMeters = payload.distanceMeters
            )
        }
    }
    
    fun distanceForRole(role: DeviceRole?): Float? {
        return participantCache.values.firstOrNull { it.role == role }?.distanceMeters
    }

    suspend fun emitTimingRequest(payload: TimingEventRequestPayload) {
        _timingRequests.emit(payload)
    }

    suspend fun broadcastTimingRequest(payload: TimingEventRequestPayload) {
        realtimeChannel?.broadcast("timing_request", payload)
    }

    suspend fun broadcastLaunchRequest(payload: LaunchDetectorPayload) {
        realtimeChannel?.broadcast("launch_detector", payload)
    }

    suspend fun emitLaunchRequest(payload: LaunchDetectorPayload) {
        _launchRequests.emit(payload)
    }

    suspend fun broadcastDetectionControl(active: Boolean) {
        realtimeChannel?.broadcast("detection_control", DetectionControlPayload(active))
    }

    suspend fun emitDetectionControl(active: Boolean) {
        _detectionControls.emit(DetectionControlPayload(active))
    }

    fun isHost(): Boolean = isHostSession

    fun selfId(): String? = selfDeviceId

    fun registerLanParticipant(deviceId: String, deviceName: String? = null, lanReady: Boolean = true) {
        upsertParticipant(deviceId) { current ->
            (current ?: ParticipantState(deviceId = deviceId, deviceName = deviceName)).copy(lanReady = lanReady, deviceName = deviceName ?: current?.deviceName)
        }
    }

    fun beginOfflineHostSession(hostDeviceId: String, hostDeviceName: String? = null) {
        close()
        selfDeviceId = hostDeviceId
        isHostSession = true
        upsertParticipant(hostDeviceId) { ParticipantState(deviceId = hostDeviceId, deviceName = hostDeviceName, lanReady = true) }
        _syncMode.value = SyncMode.LAN_ONLY
        scope.launch { _statusMessages.emit(StatusMessage("Hosting LAN-only lobby (offline).")) }
    }

    fun beginOfflineClientSession(deviceId: String, deviceName: String? = null) {
        close()
        selfDeviceId = deviceId
        isHostSession = false
        upsertParticipant(deviceId) { ParticipantState(deviceId = deviceId, deviceName = deviceName, lanReady = false) }
        _syncMode.value = SyncMode.LAN_ONLY
        scope.launch { _statusMessages.emit(StatusMessage("Joined LAN-only lobby (offline).")) }
    }

    fun close() {
        closeChannel()
        currentCode = null
        currentLobbyId = null
        participantCache.clear()
        _participants.value = emptyList()
        _syncMode.value = SyncMode.LAN_ONLY
    }
    
    private fun closeChannel() {
        channelCollectors.forEach { it.cancel() }
        channelCollectors.clear()
        realtimeChannel?.let { channel ->
            scope.launch { channel.unsubscribe() }
        }
        realtimeChannel = null
    }

    private suspend fun subscribeToChannel(sessionCode: String) {
        if (currentCode == sessionCode && realtimeChannel != null) return
        closeChannel()

        val channel: RealtimeChannel = supabaseClient.realtime.channel("$CHANNEL_PREFIX$sessionCode") {
            broadcast { acknowledgeBroadcasts = true }
        }
        channel.subscribe(blockUntilSubscribed = true)

        realtimeChannel = channel
        currentCode = sessionCode
        collectChannelEvents(channel)
    }
    
    private fun collectChannelEvents(channel: RealtimeChannel) {
        channelCollectors += scope.launch {
            channel.broadcastFlow<ClientJoinPayload>("client_join").collect(::handleClientJoin)
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<HostOfferPayload>("lan_offer").collect { _hostOffers.emit(it) }
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<LanReadyPayload>("lan_ready").collect(::handleLanReady)
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<StatusMessage>("status").collect { _statusMessages.emit(it) }
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<RoleAssignmentPayload>("role_assignment").collect(::handleRoleAssignment)
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<SyncModePayload>("sync_mode").collect { _syncMode.emit(it.mode) }
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<TimingEventPayload>("timing_event").collect(::consumeSupabaseTimingEvent)
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<LaunchDetectorPayload>("launch_detector").collect { _launchRequests.emit(it) }
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<DetectionControlPayload>("detection_control").collect { _detectionControls.emit(it) }
        }
        channelCollectors += scope.launch {
            channel.broadcastFlow<TimingEventRequestPayload>("timing_request").collect { _timingRequests.emit(it) }
        }
    }

    private suspend fun handleClientJoin(payload: ClientJoinPayload) {
        _clientJoins.emit(payload)
        upsertParticipant(payload.deviceId) { current ->
            (current ?: ParticipantState(deviceId = payload.deviceId, deviceName = payload.nickname)).copy(
                lanReady = false,
                deviceName = payload.nickname ?: current?.deviceName
            )
        }
        if (isHostSession) {
            realtimeChannel?.broadcast("sync_mode", SyncModePayload(_syncMode.value))
            // Re-broadcast all existing roles to sync the new client's state.
            participantCache.values.forEach { p ->
                if (p.role != null) {
                    realtimeChannel?.broadcast("role_assignment", RoleAssignmentPayload(p.deviceId, p.role, p.distanceMeters))
                }
            }
            // Auto-assign FINISH role to the first client to join.
            if (participantCache.size == 2) {
                val client = participantCache.values.firstOrNull { it.deviceId != selfDeviceId }
                client?.let {
                    if (it.role == null) assignRole(it.deviceId, DeviceRole.FINISH)
                }
            }
        }
    }
    
    private suspend fun handleLanReady(payload: LanReadyPayload) {
        _lanReady.emit(payload)
        upsertParticipant(payload.deviceId) { current ->
            (current ?: ParticipantState(deviceId = payload.deviceId)).copy(lanReady = true)
        }
    }
    
    private suspend fun handleRoleAssignment(payload: RoleAssignmentPayload) {
        upsertParticipant(payload.deviceId) { current ->
            (current ?: ParticipantState(deviceId = payload.deviceId)).copy(
                role = payload.role,
                distanceMeters = payload.distanceMeters
            )
        }
    }

    private suspend fun recordTimingEvent(payload: TimingEventPayload, persist: Boolean) {
        _timingEvents.emit(payload)
        if (persist) {
            persistTimingEvent(payload)
        }
    }

    private suspend fun persistTimingEvent(payload: TimingEventPayload) {
        val lobbyId = currentLobbyId ?: return
        runCatching {
            // Format timestamp in a way compatible with minSdk 24
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            val isoTimestamp = sdf.format(Date(payload.timestamp))

            supabaseClient.postgrest["timing_events"].insert(
                buildJsonObject {
                    put("lobby_id", lobbyId)
                    put("device_id", payload.deviceId)
                    payload.role?.let { put("role", it.name) } ?: put("role", JsonNull)
                    put("event_type", payload.eventType.name)
                    put("event_timestamp", isoTimestamp)
                    put("source", payload.transport.name)
                }
            )
        }
    }

    private fun upsertParticipant(deviceId: String, builder: (ParticipantState?) -> ParticipantState) {
        val updated = builder(participantCache[deviceId])
        participantCache[deviceId] = updated
        _participants.value = participantCache.values.toList()
    }

    private fun generateSessionCode(): String =
        (Random.nextInt(0, 10000)).toString().padStart(4, '0')
}
