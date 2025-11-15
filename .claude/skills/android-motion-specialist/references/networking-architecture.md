# Networking Architecture Reference

## Network Components Overview

### 1. Supabase Integration (Cloud)

**Purpose**: Initial device discovery and lobby management

#### SupabaseClientProvider.kt
- Singleton providing Supabase client
- Reads credentials from BuildConfig
- Required properties in `local.properties`:
  ```
  supabase.url=https://<project>.supabase.co
  supabase.anon.key=<anon-key>
  ```

#### LobbyRepository.kt
- Creates/joins lobbies (4-digit codes)
- Manages participant roles (START, SPLIT, FINISH)
- Publishes/subscribes to Realtime channels
- Handles LAN handshake via `lan_offer` messages

**Realtime Flow**:
1. Host creates lobby → generates session code
2. Host broadcasts LAN IP/port via Realtime
3. Clients join lobby → receive LAN details
4. Both sides switch to LAN socket

### 2. LAN Networking (Local)

**Purpose**: Low-latency timing sync on local network

#### LanSocketServer.kt (Host)
```kotlin
class LanSocketServer(private val port: Int = 9898)
```
- Listens on TCP port 9898
- Accepts client connections
- Receives timing events
- Broadcasts to all connected clients

#### LanSocketClient.kt (Client)
```kotlin
class LanSocketClient(private val hostIp: String, private val port: Int = 9898)
```
- Connects to host's IP:port
- Sends timing events
- Receives timing broadcasts

#### LanMessageCodec.kt
- Serializes/deserializes messages
- Protocol: JSON over TCP
- Message types:
  - `START`: Start gate triggered
  - `SPLIT`: Split timing
  - `FINISH`: Finish timing

#### LanInfoProvider.kt
- Discovers device's LAN IP address
- Gets WiFi SSID
- Validates network connectivity

## Lobby Flow

### Host Workflow
1. **Create Lobby**:
   ```kotlin
   lobbyRepository.createLobby(deviceId, deviceName)
   ```
   - Generates 4-digit session code
   - Inserts lobby row in Supabase

2. **Start LAN Server**:
   ```kotlin
   lanServer = LanSocketServer(port = 9898)
   lanServer.start()
   ```

3. **Broadcast LAN Offer**:
   ```kotlin
   supabase.realtime.channel(sessionCode)
       .broadcast("lan_offer", {
           "ip" to localIp,
           "port" to 9898
       })
   ```

4. **Assign Roles**:
   - Update participant role in database
   - Broadcast role changes via Realtime

### Client Workflow
1. **Join Lobby**:
   ```kotlin
   lobbyRepository.joinLobby(sessionCode, deviceId, deviceName)
   ```

2. **Subscribe to LAN Offer**:
   ```kotlin
   channel.on("lan_offer") { payload ->
       val hostIp = payload["ip"]
       val port = payload["port"]
       connectToHost(hostIp, port)
   }
   ```

3. **Connect LAN Socket**:
   ```kotlin
   lanClient = LanSocketClient(hostIp, port)
   lanClient.connect()
   ```

## Timing Sync Modes

### Mode 1: Supabase Realtime
- **Use**: When LAN unavailable or testing
- **Latency**: ~100-500ms
- **Method**: Broadcast timing events through Realtime
- **Storage**: `timing_events` table

### Mode 2: Local LAN
- **Use**: Production timing (lowest latency)
- **Latency**: ~1-10ms
- **Method**: Direct TCP socket communication
- **Storage**: `timing_events` table (transport = "LAN")

## Role-Based Triggers

### Roles
- **START**: Triggers when runner enters start gate
- **SPLIT**: Optional mid-course checkpoint
- **FINISH**: Final timing at finish line

### Event Structure
```kotlin
data class TimingEvent(
    val eventType: String,  // "START", "SPLIT", "FINISH"
    val timestamp: Long,    // System.currentTimeMillis()
    val deviceId: String,
    val transport: String   // "SUPABASE" or "LAN"
)
```

### Broadcasting
```kotlin
// Via LAN
lanClient.sendMessage(timingEvent.toJson())

// Via Supabase
channel.broadcast(eventType, timingEvent)
```

## Network Debugging

### Common Issues

**1. LAN Socket Won't Connect**
- Check both devices on same WiFi
- Verify no firewall blocking port 9898
- Confirm host IP is reachable (`ping`)

**2. Supabase Realtime Delays**
- Check internet connection
- Verify Supabase credentials
- Monitor Realtime channel subscriptions

**3. Missed Timing Events**
- Check socket connection state
- Verify role assignments match
- Monitor message codec serialization

### Logging
```kotlin
// LanSocketServer
Log.d("LanServer", "Client connected: ${socket.remoteAddress}")

// LanSocketClient
Log.d("LanClient", "Connected to $hostIp:$port")

// Realtime
channel.on("*") { event ->
    Log.d("Realtime", "Event: ${event.eventType}")
}
```

## Security Considerations

- Session codes are 4 digits (10,000 combinations)
- Supabase RLS policies should restrict access
- LAN traffic is unencrypted (local network only)
- Device IDs should be stable (UUID-based)
