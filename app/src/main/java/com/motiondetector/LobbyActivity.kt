package com.motiondetector

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.lifecycle.lifecycleScope
import io.github.jan.supabase.exceptions.HttpRequestException
import com.motiondetector.databinding.ActivityLobbyBinding
import com.motiondetector.lobby.DeviceRole
import com.motiondetector.lobby.DeviceIdProvider
import com.motiondetector.lobby.LaunchDetectorPayload
import com.motiondetector.lobby.LobbyRepository
import com.motiondetector.lobby.LobbySessionManager
import com.motiondetector.lobby.LobbySession
import com.motiondetector.lobby.ParticipantRoleAdapter
import com.motiondetector.lobby.SyncMode
import com.motiondetector.lobby.TimingEventPayload
import com.motiondetector.lobby.TimingEventType
import com.motiondetector.lobby.TimingTransport
import com.motiondetector.lobby.TimingEventRequestPayload
import com.motiondetector.lobby.DetectionControlPayload
import com.motiondetector.lobby.LanHelloPayload
import com.motiondetector.lobby.RoleAssignmentPayload
import com.motiondetector.network.LanInfoProvider
import com.motiondetector.network.LanManager
import com.motiondetector.network.LanMessageCodec
import com.motiondetector.network.LanMessageType
import com.motiondetector.network.LanDiscoveryPayload
import com.motiondetector.network.LanEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlin.random.Random

class LobbyActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLobbyBinding
    private val lobbyRepository = LobbyRepository()
    private lateinit var lanInfoProvider: LanInfoProvider
    private lateinit var lanManager: LanManager
    private var currentSession: LobbySession? = null
    private var isHost = false
    private var offlineLobby = false
    private var pendingLanDiscovery: LanDiscoveryPayload? = null
    private val deviceId by lazy { DeviceIdProvider.getDeviceId(this) }
    private val deviceName by lazy { DeviceIdProvider.getDeviceName(this) }
    private lateinit var participantAdapter: ParticipantRoleAdapter
    private var currentSyncMode = SyncMode.LAN_ONLY
    private val timingController = object : LobbySessionManager.TimingController {
        override val deviceId: String
            get() = this@LobbyActivity.deviceId

        override fun currentRole(): DeviceRole? = lobbyRepository.roleForDevice(deviceId)

        override fun isHost(): Boolean = lobbyRepository.isHost()

        override fun requestTimingEvent(eventType: TimingEventType, markerLabel: String?) {
            lifecycleScope.launch { handleTimingRequest(eventType, markerLabel) }
        }

        override fun requestDetectionState(active: Boolean) {
            lifecycleScope.launch { handleDetectionRequest(active) }
        }
    }

    private var permissionCompleter: CompletableDeferred<Boolean>? = null
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionCompleter?.complete(granted)
        permissionCompleter = null
        if (!granted) {
            Toast.makeText(this, "Location permission is required to read Wi-Fi details", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLobbyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        lanInfoProvider = LanInfoProvider(this)
        lanManager = LanManager(lifecycleScope, lanInfoProvider)
        binding.syncModeGroup.isEnabled = true
        setupParticipantList()
        setupSyncModeToggle()
        setupLanDiscoveryButton()
        applySyncModeUi(currentSyncMode)
        LobbySessionManager.timingController = timingController

        binding.openDetectorButton.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
            lifecycleScope.launch { notifyPeersDetectorLaunch() }
        }
        binding.hostLobbyButton.setOnClickListener {
            lifecycleScope.launch { handleHostFlow() }
        }
        binding.joinLobbyButton.setOnClickListener {
            lifecycleScope.launch { handleJoinFlow() }
        }

        updateNetworkLabels()
        observeRepositoryFlows()
        observeLanManagerFlows()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (LobbySessionManager.timingController === timingController) {
            LobbySessionManager.timingController = null
        }
        lobbyRepository.close()
        lanManager.cleanup()
    }

    private suspend fun handleHostFlow() {
        if (!ensureLocationPermission()) return

        val hostIp = lanInfoProvider.getLocalIpAddress()
        if (hostIp.isNullOrBlank()) {
            toast("Connect to the mobile router Wi-Fi before hosting.")
            return
        }

        if (!currentSyncMode.usesSupabase()) {
            appendLog("Hosting LAN-only lobby (no Supabase).")
            startOfflineHostLobby(hostIp)
            return
        }

        val session = try {
            val created = lobbyRepository.createLobby(
                hostDeviceId = deviceId,
                hostDeviceName = deviceName,
                hostIp = hostIp,
                lanPort = LAN_PORT
            )
            offlineLobby = false
            created
        } catch (error: Exception) {
            if (currentSyncMode.usesLan()) {
                appendLog("Supabase unreachable. Falling back to LAN-only hosting.")
                toast("Supabase offline. Hosting over LAN only.")
                currentSyncMode = SyncMode.LAN_ONLY
                applySyncModeUi(currentSyncMode)
                startOfflineHostLobby(hostIp)
            } else {
                val friendly = when (error) {
                    is HttpRequestException -> "Supabase unreachable. Connect to the internet for discovery."
                    else -> "Failed to create lobby: ${error.message ?: error::class.java.simpleName}"
                }
                appendLog(friendly)
                toast(friendly)
            }
            return
        }
        currentSession = session
        isHost = true
        binding.syncModeGroup.isEnabled = true
        binding.sessionCodeText.text = "Session Code: ${session.sessionCode}"
        appendLog("Lobby ${session.sessionCode} created. Share the 4-digit code.")
        if (currentSyncMode.usesLan()) {
            lanManager.startServer(LAN_PORT)
            lanManager.startDiscoveryBroadcast(session)
            binding.lanStatusText.text = "LAN server at ${lanInfoProvider.getLocalIpAddress() ?: "--"}:$LAN_PORT"
        } else {
            lanManager.stopServer()
            binding.lanStatusText.text = "LAN disabled (Supabase-only mode)"
        }
        if (currentSyncMode.usesSupabase()) {
            lifecycleScope.launch { lobbyRepository.setSyncMode(currentSyncMode) }
        }
    }

    private suspend fun handleJoinFlow() {
        if (!ensureLocationPermission()) return

        if (!currentSyncMode.usesSupabase()) {
            val discovery = pendingLanDiscovery
            if (discovery == null) {
                toast(getString(R.string.lan_join_requires_discovery))
                return
            }
            appendLog("Joining LAN-only session via discovery payload.")
            startOfflineJoinSession(discovery)
            return
        }

        val code = binding.joinCodeInput.text?.toString()?.trim()
        if (code.isNullOrBlank() || code.length != 4) {
            toast("Enter the 4-digit lobby code.")
            return
        }

        val session = try {
            val joined = lobbyRepository.joinLobby(
                sessionCode = code,
                deviceId = deviceId,
                deviceName = deviceName,
                localIp = lanInfoProvider.getLocalIpAddress()
            )
            offlineLobby = false
            joined
        } catch (error: Exception) {
            val fallbackDiscovery = pendingLanDiscovery
            if (currentSyncMode.usesLan() && fallbackDiscovery?.sessionCode == code) {
                appendLog("Supabase unreachable. Joining via LAN beacon.")
                toast("Supabase offline. Joining via LAN beacon.")
                currentSyncMode = SyncMode.LAN_ONLY
                applySyncModeUi(currentSyncMode)
                startOfflineJoinSession(fallbackDiscovery)
            } else {
                val friendly = when (error) {
                    is HttpRequestException -> "Supabase unreachable. Confirm the host has internet access."
                    else -> "Failed to join lobby: ${error.message ?: error::class.java.simpleName}"
                }
                appendLog(friendly)
                toast(friendly)
            }
            return
        }
        currentSession = session
        isHost = false
        pendingLanDiscovery = null
        binding.syncModeGroup.isEnabled = false
        binding.sessionCodeText.text = "Session Code: ${session.sessionCode}"
        appendLog("Joined lobby ${session.sessionCode}. Waiting for host LAN details...")
    }

    private fun startOfflineHostLobby(hostIp: String) {
        offlineLobby = true
        lobbyRepository.beginOfflineHostSession(deviceId, deviceName)
        val session = LobbySession(
            sessionCode = generateOfflineSessionCode(),
            isHost = true,
            hostLocalIp = hostIp,
            lanPort = LAN_PORT
        )
        currentSession = session
        currentSyncMode = SyncMode.LAN_ONLY
        applySyncModeUi(currentSyncMode)
        binding.syncModeGroup.isEnabled = false
        isHost = true
        binding.sessionCodeText.text = "Session Code: ${session.sessionCode}"
        binding.clientCountText.text = "Connected clients: 0"
        appendLog("Hosting LAN-only lobby ${session.sessionCode}. Devices must use LAN discovery.")
        lanManager.startServer(LAN_PORT)
        lanManager.startDiscoveryBroadcast(session)
    }

    private suspend fun startOfflineJoinSession(payload: LanDiscoveryPayload) {
        offlineLobby = true
        pendingLanDiscovery = null
        lobbyRepository.beginOfflineClientSession(deviceId, deviceName)
        currentSyncMode = SyncMode.LAN_ONLY
        applySyncModeUi(currentSyncMode)
        binding.syncModeGroup.isEnabled = false
        val session = LobbySession(
            sessionCode = payload.sessionCode,
            isHost = false,
            hostLocalIp = payload.hostIp,
            lanPort = payload.lanPort
        )
        currentSession = session
        isHost = false
        binding.sessionCodeText.text = "Session Code: ${session.sessionCode}"
        appendLog("Connected to LAN-only lobby ${session.sessionCode}.")
        connectLanClient(payload.hostIp, payload.lanPort)
    }

    private fun generateOfflineSessionCode(): String =
        Random.nextInt(0, 10000).toString().padStart(4, '0')

    private suspend fun connectLanClient(hostIp: String, port: Int) {
        if (!currentSyncMode.usesLan()) return
        appendLog("Connecting to host at $hostIp:$port via LAN...")
        val connected = lanManager.connectToServer(hostIp, port)
        if (connected) {
            binding.lanStatusText.text = "LAN connected to $hostIp:$port"
            appendLog("LAN connection established")
            // Launch sendLanHello in a separate coroutine to ensure connection is fully established
            lifecycleScope.launch {
                sendLanHello()
                // In LAN-only mode, the host marks us as ready upon receiving hello.
                // In Supabase-hybrid mode, LobbyRepository handles this.
                if (currentSyncMode.usesSupabase()) {
                    lobbyRepository.notifyLanReady(deviceId, lanInfoProvider.getLocalIpAddress())
                }
            }
        } else {
            appendLog("LAN connection failed")
        }
    }

    private fun observeLanManagerFlows() {
        lifecycleScope.launch {
            lanManager.incomingEnvelopes.collect { handleLanMessage(it) }
        }
        lifecycleScope.launch {
            lanManager.serverClientCount.collect { count ->
                binding.clientCountText.text = "Connected clients: $count"
            }
        }
    }

    private fun observeRepositoryFlows() {
        lifecycleScope.launch {
            lobbyRepository.statusMessages.collect { appendLog(it.message) }
        }

        lifecycleScope.launch {
            lobbyRepository.clientJoins.collect { payload ->
                if (lobbyRepository.isHost()) {
                    appendLog("Client ${payload.deviceId} requested to join.")
                    if (currentSyncMode.usesLan()) {
                        lobbyRepository.announceHostOffer(
                            hostDeviceId = deviceId,
                            hostIp = lanInfoProvider.getLocalIpAddress(),
                            port = LAN_PORT
                        )
                    }
                }
            }
        }

        lifecycleScope.launch {
            lobbyRepository.hostOffers.collect { offer ->
                if (!lobbyRepository.isHost() && offer.hostLocalIp != null && currentSyncMode.usesLan()) {
                    appendLog("Host LAN endpoint ${offer.hostLocalIp}:${offer.port}")
                    connectLanClient(offer.hostLocalIp, offer.port)
                }
            }
        }

        lifecycleScope.launch {
            lobbyRepository.lanReady.collect { payload ->
                appendLog("Device ${payload.deviceId} connected over LAN (${payload.localIp ?: "unknown"})")
            }
        }

        lifecycleScope.launch {
            lobbyRepository.participants.collect { participants ->
                participantAdapter.submitList(participants)
                val myRole = participants.firstOrNull { it.deviceId == deviceId }?.role
                val roleLabel = myRole?.name ?: "Unassigned"
                binding.assignedRoleText.text = "This device role: $roleLabel"
            }
        }

        lifecycleScope.launch {
            lobbyRepository.timingEvents.collect { payload ->
                val marker = payload.markerLabel?.let { "[$it]" } ?: ""
                appendLog("Timing ${payload.eventType.name.lowercase()} $marker from ${payload.deviceId} via ${payload.transport}")
                LobbySessionManager.emitTimingEvent(payload)
            }
        }

        lifecycleScope.launch {
            lobbyRepository.timingRequests.collect { payload ->
                if (lobbyRepository.isHost()) {
                    appendLog("Processing timing request ${payload.eventType.name.lowercase()} from ${payload.deviceId}")
                    triggerTimingEvent(
                        eventType = payload.eventType,
                        bypassRoleCheck = true,
                        markerOverride = payload.markerLabel,
                        sourceDeviceId = payload.deviceId
                    )
                }
            }
        }

        lifecycleScope.launch {
            lobbyRepository.detectionControls.collect { payload ->
                LobbySessionManager.emitDetectionState(payload.active)
            }
        }

        lifecycleScope.launch {
            lobbyRepository.launchRequests.collect { payload ->
                if (payload.deviceId == deviceId) return@collect
                appendLog("Host requested opening Motion Detector. Launching now.")
                startActivity(Intent(this@LobbyActivity, MainActivity::class.java))
            }
        }

        lifecycleScope.launch {
            lobbyRepository.syncMode.collect { mode ->
                currentSyncMode = mode
                applySyncModeUi(mode)
            }
        }
    }

    private suspend fun ensureLocationPermission(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            return true
        }
        val deferred = CompletableDeferred<Boolean>()
        permissionCompleter?.cancel()
        permissionCompleter = deferred
        permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        return deferred.await()
    }

    private fun updateNetworkLabels() {
        val ip = lanInfoProvider.getLocalIpAddress()
        binding.networkStatusText.text = if (ip.isNullOrEmpty()) {
            "Network: Not connected"
        } else {
            "Network: Connected to router"
        }
        binding.localIpText.text = "Local IP: ${ip ?: "--"}"
    }

    private fun setupParticipantList() {
        participantAdapter = ParticipantRoleAdapter(
            context = this,
            isHostProvider = { lobbyRepository.isHost() }
        ) { deviceId, role, distance ->
            lifecycleScope.launch {
                lobbyRepository.assignRole(deviceId, role, distance)
                if (currentSyncMode.usesLan() && lobbyRepository.isHost()) {
                    sendLanRoleAssignment(RoleAssignmentPayload(deviceId, role, distance))
                }
            }
        }
        binding.participantList.layoutManager = LinearLayoutManager(this)
        binding.participantList.adapter = participantAdapter
    }

    private fun setupSyncModeToggle() {
        binding.syncModeGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                binding.syncLanOnlyButton.id -> SyncMode.LAN_ONLY
                else -> SyncMode.SUPABASE_ONLY
            }
            if (offlineLobby && mode.usesSupabase()) {
                toast("Offline lobbies support LAN mode only.")
                binding.syncLanOnlyButton.isChecked = true
                return@setOnCheckedChangeListener
            }
            if (mode == currentSyncMode) return@setOnCheckedChangeListener
            currentSyncMode = mode
            val shouldPropagate = lobbyRepository.isHost() && mode.usesSupabase() && !offlineLobby
            applySyncModeUi(mode, propagateToRepository = shouldPropagate)
        }
        applySyncModeUi(currentSyncMode)
    }

    
    private fun applySyncModeUi(mode: SyncMode, propagateToRepository: Boolean = false) {
        binding.syncLanOnlyButton.isChecked = mode == SyncMode.LAN_ONLY
        binding.syncSupabaseOnlyButton.isChecked = mode == SyncMode.SUPABASE_ONLY

        binding.lanDiscoverButton.isEnabled = mode.usesLan()
        binding.lanDiscoverButton.alpha = if (mode.usesLan()) 1f else 0.5f

        if (!mode.usesLan()) {
            binding.lanStatusText.text = "LAN disabled (Supabase mode)"
        }

        if (!lobbyRepository.isHost()) {
            if (!mode.usesLan()) {
                lanManager.disconnectFromServer()
            }
            return
        }

        binding.syncModeGroup.isEnabled = !offlineLobby
        if (mode.usesLan()) {
            lanManager.startServer(LAN_PORT)
        } else {
            lanManager.stopServer()
        }
        if (propagateToRepository) {
            lifecycleScope.launch { lobbyRepository.setSyncMode(mode) }
        }
    }

    private fun handleLanMessage(envelope: LanEnvelope) {
        when (envelope.type) {
            LanMessageType.TIMING_EVENT -> {
                envelope.timing?.let {
                    lifecycleScope.launch { lobbyRepository.consumeLanTimingEvent(it) }
                }
            }
            LanMessageType.LAUNCH_DETECTOR -> {
                envelope.launch?.let {
                    lifecycleScope.launch { lobbyRepository.emitLaunchRequest(it) }
                }
            }
            LanMessageType.TIMING_REQUEST -> {
                envelope.timingRequest?.let { payload ->
                    lifecycleScope.launch {
                        lobbyRepository.emitTimingRequest(payload)
                        if (lobbyRepository.isHost()) {
                            triggerTimingEvent(
                                eventType = payload.eventType,
                                bypassRoleCheck = true,
                                markerOverride = payload.markerLabel,
                                sourceDeviceId = payload.deviceId
                            )
                        }
                    }
                }
            }
            LanMessageType.DETECTION_CONTROL -> {
                envelope.detection?.let { detection ->
                    lifecycleScope.launch { lobbyRepository.emitDetectionControl(detection.active) }
                }
            }
            LanMessageType.SESSION_HELLO -> {
                envelope.hello?.let { hello ->
                    android.util.Log.d("LobbyActivity", "Received SESSION_HELLO from ${hello.deviceId} (${hello.nickname})")
                    appendLog("Device ${hello.deviceId} connected over LAN (hello).")
                    // The host now marks the participant as LAN ready upon receiving hello.
                    lobbyRepository.registerLanParticipant(hello.deviceId, hello.nickname, lanReady = true)
                    android.util.Log.d("LobbyActivity", "Registered participant: ${hello.deviceId}, participants count: ${lobbyRepository.participants.value.size}")
                    if (lobbyRepository.isHost() && currentSyncMode.usesLan()) {
                        lifecycleScope.launch {
                            lobbyRepository.participants.value.forEach { participant ->
                                if (participant.role != null) {
                                    sendLanRoleAssignment(RoleAssignmentPayload(participant.deviceId, participant.role, participant.distanceMeters))
                                }
                            }
                        }
                    }
                }
            }
            LanMessageType.ROLE_ASSIGNMENT -> {
                envelope.roleAssignment?.let { payload ->
                    lifecycleScope.launch {
                        lobbyRepository.consumeRoleAssignment(payload)
                    }
                }
            }
        }
    }

    
    private fun setupLanDiscoveryButton() {
        binding.lanDiscoverButton.setOnClickListener {
            if (lobbyRepository.isHost()) {
                toast("Already hosting this lobby.")
                return@setOnClickListener
            }
            if (!currentSyncMode.usesLan()) {
                toast(getString(R.string.lan_discovery_disabled))
                return@setOnClickListener
            }
            lifecycleScope.launch {
                binding.lanDiscoverButton.isEnabled = false
                binding.lanDiscoverButton.text = getString(R.string.lan_discovering)
                val payload = lanManager.listenForDiscovery()
                binding.lanDiscoverButton.text = getString(R.string.lan_discover_button)
                binding.lanDiscoverButton.isEnabled = true
                if (payload == null) {
                    toast(getString(R.string.lan_discovery_failed))
                } else {
                    appendLog(getString(R.string.lan_discovery_found, payload.hostIp))
                    pendingLanDiscovery = payload
                    binding.joinCodeInput.setText(payload.sessionCode)
                    handleJoinFlow()
                }
            }
        }
    }

    private fun triggerTimingEvent(
        eventType: TimingEventType,
        bypassRoleCheck: Boolean = false,
        markerOverride: String? = null,
        sourceDeviceId: String = this.deviceId
    ) {
        val assignedRole = lobbyRepository.roleForDevice(sourceDeviceId)
        if (!bypassRoleCheck) {
            val localAssignedRole = lobbyRepository.roleForDevice(this.deviceId)
            val roleMatches = when (eventType) {
                TimingEventType.START -> localAssignedRole == DeviceRole.START
                TimingEventType.SPLIT -> localAssignedRole?.isSplitRole() == true
                TimingEventType.FINISH -> localAssignedRole == DeviceRole.FINISH
            }
            if (!roleMatches) {
                toast("Assign the ${eventType.name.lowercase()} role to this device first.")
                return
            }
        }
        val marker = markerOverride ?: assignedRole?.markerLabel ?: defaultMarkerLabel(eventType)
        lifecycleScope.launch {
            val usesSupabase = currentSyncMode == SyncMode.SUPABASE_ONLY
            val transport = if (usesSupabase) TimingTransport.SUPABASE else TimingTransport.LAN
            val payload = lobbyRepository.submitTimingEvent(
                eventType = eventType,
                deviceId = sourceDeviceId,
                transport = transport,
                markerLabel = marker
            )
            if (currentSyncMode.usesLan()) {
                sendLanTimingPayload(payload)
            }
        }
    }

    private fun sendLanTimingPayload(payload: TimingEventPayload) {
        if (!currentSyncMode.usesLan()) return
        val serialized = LanMessageCodec.encodeTimingEvent(payload)
        if (lobbyRepository.isHost()) {
            lanManager.broadcastToClients(serialized)
        } else {
            lanManager.sendToServer(serialized)
        }
    }

    private suspend fun sendLanHello() {
        if (lobbyRepository.isHost() || !currentSyncMode.usesLan()) return
        val serialized = LanMessageCodec.encodeHello(
            LanHelloPayload(
                deviceId = deviceId,
                nickname = deviceName
            )
        )
        android.util.Log.d("LobbyActivity", "Sending LAN hello: deviceId=$deviceId, nickname=$deviceName")
        lanManager.sendToServerSync(serialized)
    }

    private suspend fun handleTimingRequest(eventType: TimingEventType, markerOverride: String? = null) {
        if (lobbyRepository.isHost()) {
            triggerTimingEvent(eventType, markerOverride = markerOverride, bypassRoleCheck = true)
            return
        }
        val assignedRole = lobbyRepository.roleForDevice(deviceId)
        val payload = TimingEventRequestPayload(
            deviceId = deviceId,
            eventType = eventType,
            localTimestamp = System.currentTimeMillis(),
            markerLabel = markerOverride ?: assignedRole?.markerLabel
        )
        if (currentSyncMode == SyncMode.SUPABASE_ONLY) {
            lobbyRepository.broadcastTimingRequest(payload)
        } else {
            val serialized = LanMessageCodec.encodeTimingRequest(payload)
            lanManager.sendToServer(serialized)
        }
    }

    private suspend fun notifyPeersDetectorLaunch() {
        if (!lobbyRepository.isHost()) return
        appendLog("Requesting connected devices to open Motion Detector.")
        val payload = LaunchDetectorPayload(deviceId = deviceId)
        if (currentSyncMode.usesSupabase()) {
            lobbyRepository.broadcastLaunchRequest(payload)
        }
        if (currentSyncMode.usesLan()) {
            lobbyRepository.emitLaunchRequest(payload)
            val serialized = LanMessageCodec.encodeLaunchRequest(payload)
            lanManager.broadcastToClients(serialized)
        }
    }

    private suspend fun handleDetectionRequest(active: Boolean) {
        if (!lobbyRepository.isHost()) return
        if (currentSyncMode.usesSupabase()) {
            lobbyRepository.broadcastDetectionControl(active)
        }
        if (currentSyncMode.usesLan()) {
            lobbyRepository.emitDetectionControl(active)
            val serialized = LanMessageCodec.encodeDetectionControl(DetectionControlPayload(active))
            lanManager.broadcastToClients(serialized)
        }
        LobbySessionManager.emitDetectionState(active)
    }

    private fun sendLanRoleAssignment(payload: RoleAssignmentPayload) {
        if (!currentSyncMode.usesLan() || !lobbyRepository.isHost()) return
        val serialized = LanMessageCodec.encodeRoleAssignment(payload)
        lanManager.broadcastToClients(serialized)
    }

    private fun defaultMarkerLabel(eventType: TimingEventType): String = when (eventType) {
        TimingEventType.START -> "start"
        TimingEventType.SPLIT -> "split"
        TimingEventType.FINISH -> "finish"
    }

    private fun appendLog(message: String) {
        val existing = binding.statusLogText.text?.toString().orEmpty()
        binding.statusLogText.text = buildString {
            append(message)
            if (existing.isNotBlank()) {
                appendLine()
                append(existing)
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val LAN_PORT = 9898
    }
}
