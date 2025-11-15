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
    private var currentSyncMode = SyncMode.LAN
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
        binding.syncModeGroup.isEnabled = false
        setupParticipantList()
        setupSyncModeToggle()
        setupTimingButtons()
        setupLanDiscoveryButton()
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

        val session = try {
            val created = lobbyRepository.createLobby(
                hostDeviceId = deviceId,
                hostIp = hostIp,
                lanPort = LAN_PORT
            )
            offlineLobby = false
            created
        } catch (error: Exception) {
            if (currentSyncMode == SyncMode.LAN) {
                appendLog("Supabase unreachable. Falling back to LAN-only hosting.")
                toast("Supabase offline. Hosting over LAN only.")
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
        if (currentSyncMode == SyncMode.LAN) {
            startLanServer()
        } else {
            stopLanServer()
        }
        startLanDiscoveryBroadcast(session)
    }

    private suspend fun handleJoinFlow() {
        if (!ensureLocationPermission()) return
        val code = binding.joinCodeInput.text?.toString()?.trim()
        if (code.isNullOrBlank() || code.length != 4) {
            toast("Enter the 4-digit lobby code.")
            return
        }

        val discovery = pendingLanDiscovery
        if (discovery?.sessionCode == code) {
            appendLog("Joining LAN-only session via discovery payload.")
            toast("Connecting via LAN beacon.")
            startOfflineJoinSession(discovery)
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
            if (fallbackDiscovery?.sessionCode == code) {
                appendLog("Supabase unreachable. Joining LAN-only session via discovery.")
                toast("Supabase offline. Joining via LAN beacon.")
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
        if (lanSocketServer != null || currentSyncMode != SyncMode.LAN) return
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
        currentSyncMode = SyncMode.LAN
        binding.lanModeButton.isChecked = true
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
        currentSyncMode = SyncMode.LAN
        binding.lanModeButton.isChecked = true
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
        if (lanSocketClient != null || currentSyncMode != SyncMode.LAN) return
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
                    if (currentSyncMode == SyncMode.LAN) {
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
                if (!lobbyRepository.isHost() && offer.hostLocalIp != null && currentSyncMode == SyncMode.LAN) {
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
            lifecycleScope.launch { lobbyRepository.assignRole(deviceId, role) }
        }
        binding.participantList.layoutManager = LinearLayoutManager(this)
        binding.participantList.adapter = participantAdapter
    }

    private fun setupSyncModeToggle() {
        binding.syncModeGroup.setOnCheckedChangeListener { _, checkedId ->
            if (!lobbyRepository.isHost()) {
                binding.lanModeButton.isChecked = currentSyncMode == SyncMode.LAN
                binding.supabaseModeButton.isChecked = currentSyncMode == SyncMode.SUPABASE
                return@setOnCheckedChangeListener
            }
            if (offlineLobby && checkedId == binding.supabaseModeButton.id) {
                toast("Offline lobbies support LAN mode only.")
                binding.lanModeButton.isChecked = true
                return@setOnCheckedChangeListener
            }
            val mode = if (checkedId == binding.lanModeButton.id) SyncMode.LAN else SyncMode.SUPABASE
            lifecycleScope.launch { lobbyRepository.setSyncMode(mode) }
        }
        binding.lanModeButton.isChecked = true
    }

    private fun updateTimingButtonsState(role: DeviceRole?) {
        binding.triggerStartButton.isEnabled = role == DeviceRole.START
        binding.triggerSplitButton.isEnabled = role?.isSplitRole() == true
        binding.triggerFinishButton.isEnabled = role == DeviceRole.FINISH
    }

    private fun applySyncModeUi(mode: SyncMode) {
        when (mode) {
            SyncMode.LAN -> binding.lanModeButton.isChecked = true
            SyncMode.SUPABASE -> binding.supabaseModeButton.isChecked = true
        }
        if (!lobbyRepository.isHost()) {
            binding.syncModeGroup.isEnabled = false
            if (mode == SyncMode.SUPABASE) {
                lanSocketClient?.disconnect()
                lanSocketClient = null
                binding.lanStatusText.text = "LAN disabled (Supabase mode)"
            }
            return
        }
        binding.syncModeGroup.isEnabled = !offlineLobby
        if (mode == SyncMode.LAN) {
            startLanServer()
        } else {
            stopLanServer()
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
                    toast("Code filled. Tap Join Lobby to connect over LAN.")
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
            val transport = if (currentSyncMode == SyncMode.SUPABASE) {
                TimingTransport.SUPABASE
            } else {
                TimingTransport.LAN
            }
            val payload = lobbyRepository.submitTimingEvent(
                eventType = eventType,
                deviceId = deviceId,
                transport = transport,
                markerLabel = marker
            )
            if (transport == TimingTransport.LAN) {
                sendLanTimingPayload(payload)
            }
        }
    }

    private suspend fun sendLanTimingPayload(payload: TimingEventPayload) {
        val serialized = LanMessageCodec.encodeTimingEvent(payload)
        if (lobbyRepository.isHost()) {
            lanSocketServer?.broadcast(serialized)
        } else {
            lanSocketClient?.send(serialized)
        }
    }

    private suspend fun sendLanHello() {
        if (lobbyRepository.isHost()) return
        val serialized = LanMessageCodec.encodeHello(
            LanHelloPayload(
                deviceId = deviceId
            )
        )
        lanSocketClient?.send(serialized)
    }

    private suspend fun sendLanTimingRequest(payload: TimingEventRequestPayload) {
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
        if (currentSyncMode == SyncMode.SUPABASE) {
            lobbyRepository.broadcastTimingRequest(payload)
        } else {
            sendLanTimingRequest(payload)
        }
    }

    private suspend fun sendLanLaunchPayload(payload: LaunchDetectorPayload) {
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
        if (currentSyncMode == SyncMode.SUPABASE) {
            lobbyRepository.broadcastLaunchRequest(payload)
        } else {
            lobbyRepository.emitLaunchRequest(payload)
            sendLanLaunchPayload(payload)
        }
    }

    private suspend fun handleDetectionRequest(active: Boolean) {
        if (!lobbyRepository.isHost()) return
        if (currentSyncMode == SyncMode.SUPABASE) {
            lobbyRepository.broadcastDetectionControl(active)
        } else {
            lobbyRepository.emitDetectionControl(active)
            sendLanDetectionControl(active)
        }
        LobbySessionManager.emitDetectionState(active)
    }

    private suspend fun sendLanDetectionControl(active: Boolean) {
        val serialized = LanMessageCodec.encodeDetectionControl(DetectionControlPayload(active))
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

