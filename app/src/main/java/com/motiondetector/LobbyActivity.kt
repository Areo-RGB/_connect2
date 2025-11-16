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
import com.motiondetector.network.LanSocketClient
import com.motiondetector.network.LanSocketServer
import com.motiondetector.network.LanMessageCodec
import com.motiondetector.network.LanMessageType
import com.motiondetector.network.LanDiscoveryBroadcaster
import com.motiondetector.network.LanDiscoveryListener
import com.motiondetector.network.LanDiscoveryPayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlin.random.Random

class LobbyActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLobbyBinding
    private val lobbyRepository = LobbyRepository()
    private lateinit var lanInfoProvider: LanInfoProvider
    private var lanSocketServer: LanSocketServer? = null
    private var lanSocketClient: LanSocketClient? = null
    private val lanDiscoveryBroadcaster = LanDiscoveryBroadcaster()
    private val lanDiscoveryListener = LanDiscoveryListener()
    private var currentSession: LobbySession? = null
    private var isHost = false
    private var offlineLobby = false
    private var pendingLanDiscovery: LanDiscoveryPayload? = null
    private val deviceId by lazy { DeviceIdProvider.getDeviceId(this) }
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
        binding.syncModeGroup.isEnabled = true
        setupParticipantList()
        setupSyncModeToggle()
        setupTimingButtons()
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
    }

    override fun onDestroy() {
        super.onDestroy()
        if (LobbySessionManager.timingController === timingController) {
            LobbySessionManager.timingController = null
        }
        lobbyRepository.close()
        lanSocketServer?.stop()
        lanSocketClient?.disconnect()
        lanDiscoveryBroadcaster.stop()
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
            startLanServer()
            startLanDiscoveryBroadcast(session)
        } else {
            stopLanServer()
            lanDiscoveryBroadcaster.stop()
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

    private fun startLanServer() {
        if (lanSocketServer != null || !currentSyncMode.usesLan()) return
        val server = LanSocketServer(LAN_PORT)
        lanSocketServer = server
        server.start { message -> handleLanMessage(message) }
        binding.lanStatusText.text = "LAN server at ${lanInfoProvider.getLocalIpAddress() ?: "--"}:$LAN_PORT"
        lifecycleScope.launch {
            server.clientCount.collect { count ->
                binding.clientCountText.text = "Connected clients: $count"
            }
        }
    }

    private fun stopLanServer() {
        lanSocketServer?.stop()
        lanSocketServer = null
        binding.lanStatusText.text = "LAN disabled (Supabase mode)"
        lanDiscoveryBroadcaster.stop()
    }

    private fun startLanDiscoveryBroadcast(session: LobbySession) {
        if (!currentSyncMode.usesLan()) return
        val hostIp = session.hostLocalIp ?: lanInfoProvider.getLocalIpAddress()
        if (hostIp.isNullOrBlank()) {
            appendLog("Unable to broadcast LAN discovery: missing IP address.")
            return
        }
        lanDiscoveryBroadcaster.start(
            LanDiscoveryPayload(
                sessionCode = session.sessionCode,
                hostIp = hostIp,
                lanPort = session.lanPort
            )
        )
        appendLog("Broadcasting LAN lobby ${session.sessionCode} on $hostIp:${session.lanPort}")
    }

    private fun startOfflineHostLobby(hostIp: String) {
        offlineLobby = true
        lobbyRepository.beginOfflineHostSession(deviceId)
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
        startLanServer()
        startLanDiscoveryBroadcast(session)
    }

    private fun startOfflineJoinSession(payload: LanDiscoveryPayload) {
        offlineLobby = true
        pendingLanDiscovery = null
        lobbyRepository.beginOfflineClientSession(deviceId)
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
        payload.hostIp.let { hostIp ->
            connectLanClient(hostIp, payload.lanPort)
        }
    }

    private fun generateOfflineSessionCode(): String =
        Random.nextInt(0, 10000).toString().padStart(4, '0')

    private fun connectLanClient(hostIp: String, port: Int) {
        if (lanSocketClient != null || !currentSyncMode.usesLan()) return
        val client = LanSocketClient(port)
        lanSocketClient = client

        lifecycleScope.launch {
            appendLog("Connecting to host at $hostIp:$port via LAN...")
            runCatching {
                client.connect(hostIp) { message -> handleLanMessage(message) }
            }.onSuccess {
                binding.lanStatusText.text = "LAN connected to $hostIp:$port"
                appendLog("LAN connection established")
                lifecycleScope.launch {
                    sendLanHello()
                    lobbyRepository.notifyLanReady(
                        deviceId = deviceId,
                        ip = lanInfoProvider.getLocalIpAddress()
                    )
                }
            }.onFailure {
                appendLog("LAN connection failed: ${it.message}")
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
                updateTimingButtonsState(myRole)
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
                    triggerTimingEvent(payload.eventType, bypassRoleCheck = true)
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
        ) { deviceId, role ->
            lifecycleScope.launch {
                lobbyRepository.assignRole(deviceId, role)
                if (currentSyncMode.usesLan() && lobbyRepository.isHost()) {
                    sendLanRoleAssignment(RoleAssignmentPayload(deviceId, role))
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
                binding.syncLanSupabaseButton.id -> SyncMode.LAN_SUPABASE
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

    private fun updateTimingButtonsState(role: DeviceRole?) {
        binding.triggerStartButton.isEnabled = role == DeviceRole.START
        binding.triggerSplitButton.isEnabled = role?.isSplitRole() == true
        binding.triggerFinishButton.isEnabled = role == DeviceRole.FINISH
    }

    private fun applySyncModeUi(mode: SyncMode, propagateToRepository: Boolean = false) {
        binding.syncLanOnlyButton.isChecked = mode == SyncMode.LAN_ONLY
        binding.syncLanSupabaseButton.isChecked = mode == SyncMode.LAN_SUPABASE
        binding.syncSupabaseOnlyButton.isChecked = mode == SyncMode.SUPABASE_ONLY

        binding.lanDiscoverButton.isEnabled = mode.usesLan()
        binding.lanDiscoverButton.alpha = if (mode.usesLan()) 1f else 0.5f

        if (!mode.usesLan()) {
            binding.lanStatusText.text = "LAN disabled (Supabase mode)"
        }

        if (!lobbyRepository.isHost()) {
            if (!mode.usesLan()) {
                lanSocketClient?.disconnect()
                lanSocketClient = null
            }
            return
        }

        binding.syncModeGroup.isEnabled = !offlineLobby
        if (mode.usesLan()) {
            startLanServer()
        } else {
            stopLanServer()
        }
        if (propagateToRepository) {
            lifecycleScope.launch { lobbyRepository.setSyncMode(mode) }
        }
    }

    private fun handleLanMessage(message: String) {
        val envelope = LanMessageCodec.decode(message) ?: return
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
                                markerOverride = payload.markerLabel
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
                    appendLog("Device ${hello.deviceId} connected over LAN (hello).")
                    lobbyRepository.registerLanParticipant(hello.deviceId)
                    // Send all existing role assignments to the newly connected device
                    if (lobbyRepository.isHost() && currentSyncMode.usesLan()) {
                        lifecycleScope.launch {
                            lobbyRepository.participants.value.forEach { participant ->
                                if (participant.role != null) {
                                    sendLanRoleAssignment(RoleAssignmentPayload(participant.deviceId, participant.role))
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

    private fun setupTimingButtons() {
        binding.triggerStartButton.setOnClickListener { triggerTimingEvent(TimingEventType.START) }
        binding.triggerSplitButton.setOnClickListener { triggerTimingEvent(TimingEventType.SPLIT) }
        binding.triggerFinishButton.setOnClickListener { triggerTimingEvent(TimingEventType.FINISH) }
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
                val payload = lanDiscoveryListener.listen()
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
        markerOverride: String? = null
    ) {
        val assignedRole = lobbyRepository.roleForDevice(deviceId)
        if (!bypassRoleCheck) {
            val roleMatches = when (eventType) {
                TimingEventType.START -> assignedRole == DeviceRole.START
                TimingEventType.SPLIT -> assignedRole?.isSplitRole() == true
                TimingEventType.FINISH -> assignedRole == DeviceRole.FINISH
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
                deviceId = deviceId,
                transport = transport,
                markerLabel = marker
            )
            if (currentSyncMode.usesLan()) {
                sendLanTimingPayload(payload)
            }
        }
    }

    private suspend fun sendLanTimingPayload(payload: TimingEventPayload) {
        if (!currentSyncMode.usesLan()) return
        val serialized = LanMessageCodec.encodeTimingEvent(payload)
        if (lobbyRepository.isHost()) {
            lanSocketServer?.broadcast(serialized)
        } else {
            lanSocketClient?.send(serialized)
        }
    }

    private suspend fun sendLanHello() {
        if (lobbyRepository.isHost() || !currentSyncMode.usesLan()) return
        val serialized = LanMessageCodec.encodeHello(
            LanHelloPayload(
                deviceId = deviceId
            )
        )
        lanSocketClient?.send(serialized)
    }

    private suspend fun sendLanTimingRequest(payload: TimingEventRequestPayload) {
        if (!currentSyncMode.usesLan()) return
        val serialized = LanMessageCodec.encodeTimingRequest(payload)
        if (lanSocketClient == null) {
            appendLog("Unable to send LAN timing request. Not connected to host.")
            return
        }
        lanSocketClient?.send(serialized)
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
            sendLanTimingRequest(payload)
        }
    }

    private suspend fun sendLanLaunchPayload(payload: LaunchDetectorPayload) {
        if (!currentSyncMode.usesLan()) return
        val serialized = LanMessageCodec.encodeLaunchRequest(payload)
        if (lobbyRepository.isHost()) {
            lanSocketServer?.broadcast(serialized)
        } else {
            lanSocketClient?.send(serialized)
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
            sendLanLaunchPayload(payload)
        }
    }

    private suspend fun handleDetectionRequest(active: Boolean) {
        if (!lobbyRepository.isHost()) return
        if (currentSyncMode.usesSupabase()) {
            lobbyRepository.broadcastDetectionControl(active)
        }
        if (currentSyncMode.usesLan()) {
            lobbyRepository.emitDetectionControl(active)
            sendLanDetectionControl(active)
        }
        LobbySessionManager.emitDetectionState(active)
    }

    private suspend fun sendLanDetectionControl(active: Boolean) {
        if (!currentSyncMode.usesLan()) return
        val serialized = LanMessageCodec.encodeDetectionControl(DetectionControlPayload(active))
        lanSocketServer?.broadcast(serialized)
    }

    private suspend fun sendLanRoleAssignment(payload: RoleAssignmentPayload) {
        if (!currentSyncMode.usesLan() || !lobbyRepository.isHost()) return
        val serialized = LanMessageCodec.encodeRoleAssignment(payload)
        lanSocketServer?.broadcast(serialized)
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

