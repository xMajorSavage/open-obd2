package io.github.xmajorsavage.openobd2

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.xmajorsavage.openobd2.profiles.CustomPid
import io.github.xmajorsavage.openobd2.profiles.EcuDefinition
import io.github.xmajorsavage.openobd2.profiles.VehicleProfile
import io.github.xmajorsavage.openobd2.profiles.VehicleProfileLoader
import io.github.xmajorsavage.openobd2.protocol.DtcDatabase
import io.github.xmajorsavage.openobd2.protocol.DtcInfo
import io.github.xmajorsavage.openobd2.protocol.DtcKind
import io.github.xmajorsavage.openobd2.protocol.DtcParser
import io.github.xmajorsavage.openobd2.protocol.EcuTarget
import io.github.xmajorsavage.openobd2.protocol.Elm327Session
import io.github.xmajorsavage.openobd2.protocol.FreezeFrameDecoder
import io.github.xmajorsavage.openobd2.protocol.FreezeFrameSnapshot
import io.github.xmajorsavage.openobd2.protocol.Mode01Decoder
import io.github.xmajorsavage.openobd2.protocol.Mode01Pid
import io.github.xmajorsavage.openobd2.protocol.ObdResponse
import io.github.xmajorsavage.openobd2.protocol.ReadinessDecoder
import io.github.xmajorsavage.openobd2.protocol.ReadinessStatus
import io.github.xmajorsavage.openobd2.protocol.UdsClearResult
import io.github.xmajorsavage.openobd2.protocol.UdsClient
import io.github.xmajorsavage.openobd2.protocol.UdsDtcScanResult
import io.github.xmajorsavage.openobd2.protocol.UdsPidResult
import io.github.xmajorsavage.openobd2.protocol.VinDecoder
import io.github.xmajorsavage.openobd2.transport.BleTransport
import io.github.xmajorsavage.openobd2.transport.BluetoothClassicTransport
import io.github.xmajorsavage.openobd2.transport.ConnectionState
import io.github.xmajorsavage.openobd2.transport.MockElm327Transport
import io.github.xmajorsavage.openobd2.transport.ObdTransport
import io.github.xmajorsavage.openobd2.transport.WifiTcpTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FoundDevice(
    val name: String,
    val address: String,
    val device: BluetoothDevice,
    val likelyObd: Boolean = isLikelyObdName(name),
)

data class LastAdapter(
    val type: String, // "mock", "classic", "ble", "wifi"
    val name: String,
    val address: String = "",
    val host: String = "",
    val port: Int = WifiTcpTransport.DEFAULT_PORT,
)

data class DtcEntry(
    val code: String,
    val kind: DtcKind,
    val info: DtcInfo,
)

data class UdsScanProgress(
    val profileName: String,
    val currentEcu: String,
    val completed: Int,
    val total: Int,
)

data class TerminalLine(val text: String, val isCommand: Boolean)

data class ObdUiState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val transportName: String? = null,
    val adapterId: String? = null,
    val protocol: String? = null,
    val voltage: Double? = null,
    val vin: String? = null,
    val statusMessage: String = "Not connected",
    val busy: Boolean = false,
    val lastAdapter: LastAdapter? = null,

    // Standard OBD-II DTCs, Freeze Frame & Readiness
    val dtcs: List<DtcEntry> = emptyList(),
    val dtcsRead: Boolean = false,
    val freezeFrame: FreezeFrameSnapshot? = null,
    val readiness: ReadinessStatus? = null,
    val freezeFrameRead: Boolean = false,

    // Multi-module UDS scanner
    val selectedProfileId: String? = null,
    val udsScanProgress: UdsScanProgress? = null,
    val udsResults: List<UdsDtcScanResult> = emptyList(),
    val udsBannerMessage: String? = null,
    val udsBannerIsSgw: Boolean = false,

    // Live Data, auto-discovery, sparkline history & CSV logging
    val supportedPids: List<Mode01Pid> = Mode01Pid.LIVE_DATA,
    val pidDiscoveryDone: Boolean = false,
    val starredPids: Set<Mode01Pid> = Mode01Pid.DEFAULT_STARRED,
    val liveValues: Map<Mode01Pid, Double?> = emptyMap(),
    val liveHistory: Map<Mode01Pid, List<Double>> = emptyMap(),
    val livePolling: Boolean = false,
    val csvRecording: Boolean = false,
    val csvSampleCount: Int = 0,
    val csvStatusMessage: String? = null,

    // Terminal & BLE
    val terminal: List<TerminalLine> = emptyList(),
    val bleDevices: List<FoundDevice> = emptyList(),
    val bleScanning: Boolean = false,

    // Profiles & Mode 22 reads
    val profiles: List<VehicleProfile> = emptyList(),
    val customPidResults: Map<String, String> = emptyMap(),
) {
    val isConnected: Boolean get() = connectionState == ConnectionState.CONNECTED
}

private val OBD_KEYWORDS = listOf(
    "OBD", "ELM", "VLINK", "V-LINK", "KONNWEI", "OBDLINK", "CARISTA",
    "VGATE", "ICAR", "TONWON", "BAFX", "NEXAS", "LAUNCH", "AUTEL", "SCAN",
)

fun isLikelyObdName(name: String): Boolean {
    val upper = name.uppercase(Locale.US)
    return OBD_KEYWORDS.any { it in upper }
}

@SuppressLint("MissingPermission")
class ObdViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("open_obd2_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(ObdUiState())
    val state: StateFlow<ObdUiState> = _state.asStateFlow()

    private var transport: ObdTransport? = null
    private var session: Elm327Session? = null
    private var udsClient: UdsClient? = null
    private var stateJob: Job? = null
    private var liveJob: Job? = null
    private val ioLock = Mutex()

    // CSV trip log buffer
    private val csvRows = mutableListOf<Pair<String, Map<Mode01Pid, Double?>>>()
    private val csvPids = linkedSetOf<Mode01Pid>()

    private val bluetoothManager: BluetoothManager?
        get() = getApplication<Application>().getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    init {
        loadProfiles()
        loadPreferences()
    }

    private fun loadProfiles() {
        val assets = getApplication<Application>().assets
        val profiles = runCatching {
            assets.list("profiles").orEmpty().filter { it.endsWith(".json") }.sorted().map { name ->
                assets.open("profiles/" + name).bufferedReader().use { VehicleProfileLoader.parse(it.readText()) }
            }
        }.getOrDefault(emptyList())
        _state.update {
            it.copy(
                profiles = profiles,
                selectedProfileId = profiles.firstOrNull()?.id,
            )
        }
    }

    private fun loadPreferences() {
        val type = prefs.getString("last_type", null)
        val last = if (type != null) {
            LastAdapter(
                type = type,
                name = prefs.getString("last_name", type) ?: type,
                address = prefs.getString("last_address", "") ?: "",
                host = prefs.getString("last_host", WifiTcpTransport.DEFAULT_HOST) ?: WifiTcpTransport.DEFAULT_HOST,
                port = prefs.getInt("last_port", WifiTcpTransport.DEFAULT_PORT),
            )
        } else null

        val savedStars = prefs.getStringSet("starred_pids", null)
        val starred = if (savedStars != null) {
            savedStars.mapNotNull { name -> Mode01Pid.entries.firstOrNull { it.name == name } }.toSet()
                .ifEmpty { Mode01Pid.DEFAULT_STARRED }
        } else {
            Mode01Pid.DEFAULT_STARRED
        }

        _state.update { it.copy(lastAdapter = last, starredPids = starred) }
    }

    private fun saveLastAdapter(adapter: LastAdapter) {
        prefs.edit()
            .putString("last_type", adapter.type)
            .putString("last_name", adapter.name)
            .putString("last_address", adapter.address)
            .putString("last_host", adapter.host)
            .putInt("last_port", adapter.port)
            .apply()
        _state.update { it.copy(lastAdapter = adapter) }
    }

    // ---- Device lists -------------------------------------------------------

    fun pairedClassicDevices(): List<FoundDevice> = runCatching {
        bluetoothManager?.adapter?.bondedDevices.orEmpty()
            .map { d ->
                val n = d.name ?: "Unknown"
                FoundDevice(n, d.address, d, isLikelyObdName(n))
            }
            .sortedWith(compareByDescending<FoundDevice> { it.likelyObd }.thenBy { it.name.lowercase(Locale.US) })
    }.getOrDefault(emptyList())

    fun bluetoothEnabled(): Boolean = bluetoothManager?.adapter?.isEnabled == true

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val d = result.device
            val name = result.scanRecord?.deviceName ?: runCatching { d.name }.getOrNull() ?: "(unnamed)"
            _state.update { s ->
                if (s.bleDevices.any { it.address == d.address }) s
                else {
                    val updated = (s.bleDevices + FoundDevice(name, d.address, d))
                        .sortedWith(compareByDescending<FoundDevice> { it.likelyObd }.thenBy { it.name.lowercase(Locale.US) })
                    s.copy(bleDevices = updated)
                }
            }
        }
    }

    fun startBleScan() {
        val scanner = bluetoothManager?.adapter?.bluetoothLeScanner ?: run {
            _state.update { it.copy(statusMessage = "Bluetooth is off or not available") }
            return
        }
        _state.update { it.copy(bleDevices = emptyList(), bleScanning = true) }
        runCatching { scanner.startScan(scanCallback) }
        viewModelScope.launch {
            delay(12_000)
            stopBleScan()
        }
    }

    fun stopBleScan() {
        runCatching { bluetoothManager?.adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        _state.update { it.copy(bleScanning = false) }
    }

    // ---- Connection ---------------------------------------------------------

    fun connectMock() {
        saveLastAdapter(LastAdapter("mock", "Mock simulator"))
        connect(MockElm327Transport())
    }

    fun connectClassic(found: FoundDevice) {
        saveLastAdapter(LastAdapter("classic", found.name, address = found.address))
        connect(BluetoothClassicTransport(bluetoothManager?.adapter, found.device))
    }

    fun connectBle(found: FoundDevice) {
        stopBleScan()
        saveLastAdapter(LastAdapter("ble", found.name, address = found.address))
        connect(BleTransport(getApplication(), found.device))
    }

    fun connectWifi(host: String, port: Int) {
        val h = host.trim()
        saveLastAdapter(LastAdapter("wifi", "Wi-Fi " + h + ":" + port, host = h, port = port))
        connect(WifiTcpTransport(h, port))
    }

    fun reconnectLast() {
        val last = _state.value.lastAdapter ?: return
        when (last.type) {
            "mock" -> connectMock()
            "wifi" -> connectWifi(last.host, last.port)
            "classic" -> {
                val device = pairedClassicDevices().firstOrNull { it.address == last.address }
                if (device != null) {
                    connectClassic(device)
                } else {
                    _state.update { it.copy(statusMessage = "Saved adapter '" + last.name + "' not found in paired Bluetooth devices") }
                }
            }
            "ble" -> {
                val bt = bluetoothManager?.adapter
                val remote = runCatching { bt?.getRemoteDevice(last.address) }.getOrNull()
                if (remote != null) {
                    connect(BleTransport(getApplication(), remote))
                } else {
                    _state.update { it.copy(statusMessage = "Could not reconnect BLE device " + last.name) }
                }
            }
        }
    }

    private fun connect(t: ObdTransport) {
        viewModelScope.launch {
            disconnectInternal()
            transport = t
            val s = Elm327Session(t)
            session = s
            udsClient = UdsClient(s)
            _state.update {
                it.copy(
                    transportName = t.name,
                    statusMessage = "Connecting to " + t.name + "...",
                    busy = true,
                    dtcs = emptyList(),
                    dtcsRead = false,
                    freezeFrame = null,
                    readiness = null,
                    freezeFrameRead = false,
                    udsResults = emptyList(),
                    udsBannerMessage = null,
                    liveValues = emptyMap(),
                    liveHistory = emptyMap(),
                    pidDiscoveryDone = false,
                    vin = null,
                )
            }
            stateJob = viewModelScope.launch {
                t.connectionState.collect { cs -> _state.update { it.copy(connectionState = cs) } }
            }
            try {
                t.connect()
                _state.update { it.copy(statusMessage = "Initialising adapter...") }
                val init = ioLock.withLock { s.initialize() }
                val vin = ioLock.withLock { VinDecoder.decode(s.send("0902")) }
                _state.update {
                    it.copy(
                        adapterId = init.adapterId,
                        protocol = init.protocol,
                        voltage = init.voltage,
                        vin = vin,
                        connectionState = ConnectionState.CONNECTED,
                        statusMessage = "Connected · Discovering supported sensors...",
                    )
                }
                val discovery = ioLock.withLock { Mode01Decoder.discoverSupportedPids(s) }
                val discovered = discovery.supportedSensors.ifEmpty { Mode01Pid.LIVE_DATA }
                _state.update {
                    it.copy(
                        supportedPids = discovered,
                        pidDiscoveryDone = true,
                        statusMessage = "Connected to " + t.name + " (" + discovered.size + " live sensors found)",
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        connectionState = ConnectionState.ERROR,
                        statusMessage = e.message ?: "Connection failed",
                    )
                }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch { disconnectInternal() }
    }

    private suspend fun disconnectInternal() {
        stopLivePolling()
        stateJob?.cancel()
        stateJob = null
        runCatching { transport?.disconnect() }
        transport = null
        session = null
        udsClient = null
        _state.update {
            it.copy(
                connectionState = ConnectionState.DISCONNECTED,
                statusMessage = "Not connected",
                voltage = null,
                livePolling = false,
            )
        }
    }

    fun refreshVoltage() {
        val s = session ?: return
        viewModelScope.launch {
            val v = ioLock.withLock { runCatching { s.readVoltage() }.getOrNull() }
            if (v != null) _state.update { it.copy(voltage = v) }
        }
    }

    // ---- Fault codes, Freeze Frame & Readiness ------------------------------

    fun readDtcs() {
        val s = session ?: return notConnected()
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                val makeHint = _state.value.profiles.firstOrNull { it.id == _state.value.selectedProfileId }?.make
                val entries = mutableListOf<DtcEntry>()
                for (kind in listOf(DtcKind.STORED, DtcKind.PENDING, DtcKind.PERMANENT)) {
                    val r = ioLock.withLock { s.send(kind.command) }
                    if (r is ObdResponse.Ok) {
                        DtcParser.parse(r.lines, kind).forEach { code ->
                            entries += DtcEntry(code, kind, DtcDatabase.lookup(code, makeHint))
                        }
                    }
                }
                _state.update {
                    it.copy(
                        dtcs = entries,
                        dtcsRead = true,
                        statusMessage = "Read " + entries.size + " OBD-II fault code(s)",
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(statusMessage = e.message ?: "Reading fault codes failed") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun clearDtcs() {
        val s = session ?: return notConnected()
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                val r = ioLock.withLock { s.send("04") }
                val msg = if (r is ObdResponse.Ok) "OBD-II fault codes cleared" else "Clear failed: " + (r as ObdResponse.Error).error.message
                _state.update { it.copy(statusMessage = msg) }
                readDtcs()
            } catch (e: Exception) {
                _state.update { it.copy(statusMessage = e.message ?: "Clearing fault codes failed") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun readFreezeFrameAndReadiness() {
        val s = session ?: return notConnected()
        viewModelScope.launch {
            _state.update { it.copy(busy = true, statusMessage = "Reading Freeze Frame & Readiness monitors...") }
            try {
                val readiness = ioLock.withLock { ReadinessDecoder.decode(s.send("0101")) }
                val ff = ioLock.withLock { FreezeFrameDecoder.readFreezeFrame(s) }
                _state.update {
                    it.copy(
                        readiness = readiness,
                        freezeFrame = ff,
                        freezeFrameRead = true,
                        statusMessage = readiness?.summary ?: "Freeze Frame & Readiness updated",
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(statusMessage = e.message ?: "Failed to read Freeze Frame / Readiness") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    // ---- Multi-module UDS Full Car Scan -------------------------------------

    fun selectProfile(profileId: String) {
        _state.update { it.copy(selectedProfileId = profileId) }
    }

    fun scanAllModules(profile: VehicleProfile) {
        val uds = udsClient ?: return notConnected()
        stopLivePolling()
        viewModelScope.launch {
            val targets = profile.ecus.mapNotNull { ecu ->
                val req = ecu.requestId ?: return@mapNotNull null
                val busObj = profile.buses.firstOrNull { it.name == ecu.bus }
                EcuTarget(
                    id = ecu.id,
                    name = ecu.name,
                    requestId = req,
                    responseId = ecu.responseId,
                    bus = ecu.bus,
                    reachableWithBasicElm327 = busObj?.reachableWithBasicElm327 ?: true,
                )
            }
            _state.update {
                it.copy(
                    busy = true,
                    udsResults = emptyList(),
                    udsBannerMessage = null,
                    udsBannerIsSgw = false,
                    udsScanProgress = UdsScanProgress(profile.displayName, targets.firstOrNull()?.name ?: "", 0, targets.size),
                )
            }
            val results = mutableListOf<UdsDtcScanResult>()
            try {
                targets.forEachIndexed { idx, target ->
                    _state.update {
                        it.copy(udsScanProgress = UdsScanProgress(profile.displayName, target.id + " · " + target.name, idx, targets.size))
                    }
                    val res = ioLock.withLock { uds.readDtcs(target) }
                    results += res
                    _state.update { it.copy(udsResults = results.toList()) }
                }
                val totalFaults = results.filterIsInstance<UdsDtcScanResult.Ok>().sumOf { it.dtcs.size }
                val responding = results.count { it is UdsDtcScanResult.Ok }
                _state.update {
                    it.copy(
                        udsScanProgress = null,
                        statusMessage = "UDS scan done: " + responding + "/" + targets.size + " modules answered, " + totalFaults + " fault(s)",
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        udsScanProgress = null,
                        statusMessage = "UDS scan error: " + (e.message ?: "unknown"),
                    )
                }
            } finally {
                _state.update { it.copy(busy = false, udsScanProgress = null) }
            }
        }
    }

    fun clearUdsModule(ecu: EcuTarget) {
        val uds = udsClient ?: return notConnected()
        viewModelScope.launch {
            _state.update { it.copy(busy = true, udsBannerMessage = null, udsBannerIsSgw = false) }
            try {
                when (val res = ioLock.withLock { uds.clearDtcs(ecu) }) {
                    is UdsClearResult.Cleared -> {
                        val refreshed = ioLock.withLock { uds.readDtcs(ecu) }
                        _state.update { st ->
                            st.copy(
                                udsResults = st.udsResults.map { if (ecuOf(it).id == ecu.id) refreshed else it },
                                udsBannerMessage = ecu.id + " (" + ecu.name + "): fault codes cleared.",
                                udsBannerIsSgw = false,
                                statusMessage = "Cleared " + ecu.id,
                            )
                        }
                    }
                    is UdsClearResult.BlockedBySgw -> {
                        _state.update {
                            it.copy(
                                udsBannerMessage = ecu.id + " clear blocked (NRC 0x33): " + res.nrc.explanation,
                                udsBannerIsSgw = true,
                                statusMessage = ecu.id + " blocked by Security Gateway (NRC 0x33)",
                            )
                        }
                    }
                    is UdsClearResult.NegativeResponse -> {
                        _state.update {
                            it.copy(
                                udsBannerMessage = ecu.id + ": " + res.message,
                                udsBannerIsSgw = false,
                                statusMessage = res.message,
                            )
                        }
                    }
                    is UdsClearResult.Failed -> {
                        _state.update {
                            it.copy(
                                udsBannerMessage = ecu.id + " clear failed: " + res.reason,
                                udsBannerIsSgw = false,
                                statusMessage = res.reason,
                            )
                        }
                    }
                }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun ecuOf(r: UdsDtcScanResult): EcuTarget = when (r) {
        is UdsDtcScanResult.Ok -> r.ecu
        is UdsDtcScanResult.NegativeResponse -> r.ecu
        is UdsDtcScanResult.NoResponse -> r.ecu
    }

    // ---- Custom Mode 22 PIDs from Profiles ----------------------------------

    fun readCustomPid(profile: VehicleProfile, ecu: EcuDefinition, pid: CustomPid) {
        val uds = udsClient ?: return notConnected()
        val reqId = ecu.requestId ?: return
        val busObj = profile.buses.firstOrNull { it.name == ecu.bus }
        val target = EcuTarget(
            id = ecu.id,
            name = ecu.name,
            requestId = reqId,
            responseId = ecu.responseId,
            bus = ecu.bus,
            reachableWithBasicElm327 = busObj?.reachableWithBasicElm327 ?: true,
        )
        viewModelScope.launch {
            _state.update { it.copy(customPidResults = it.customPidResults + (pid.id to "Reading...")) }
            val text = when (val r = ioLock.withLock { uds.readCustomPid(target, pid.command, pid.responsePrefix, pid.formula) }) {
                is UdsPidResult.Value -> {
                    val formatted = "%.2f".format(Locale.US, r.value)
                    formatted + (if (pid.unit.isNotBlank()) " " + pid.unit else "") + "  [" + r.rawHex + "]"
                }
                is UdsPidResult.NegativeResponse ->
                    "NRC 0x%02X".format(r.nrcCode) + (r.nrc?.let { " (" + it.label + ")" } ?: "")
                is UdsPidResult.Error -> "Error: " + r.message
            }
            _state.update { it.copy(customPidResults = it.customPidResults + (pid.id to text)) }
        }
    }

    // ---- Live Data, Auto-discovery & CSV Logging ----------------------------

    fun rediscoverPids() {
        val s = session ?: return notConnected()
        stopLivePolling()
        viewModelScope.launch {
            _state.update { it.copy(busy = true, statusMessage = "Scanning supported Mode 01 sensors (0100..0180)...") }
            try {
                val discovery = ioLock.withLock { Mode01Decoder.discoverSupportedPids(s) }
                val list = discovery.supportedSensors.ifEmpty { Mode01Pid.LIVE_DATA }
                _state.update {
                    it.copy(
                        supportedPids = list,
                        pidDiscoveryDone = true,
                        statusMessage = "Found " + list.size + " supported sensors (" + discovery.queriedBases.size + " ranges queried)",
                    )
                }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun toggleStar(pid: Mode01Pid) {
        _state.update { st ->
            val updated = if (pid in st.starredPids) st.starredPids - pid else st.starredPids + pid
            prefs.edit().putStringSet("starred_pids", updated.map { it.name }.toSet()).apply()
            st.copy(starredPids = updated)
        }
    }

    fun startLivePolling(pids: List<Mode01Pid>) {
        stopLivePolling()
        val s = session ?: return notConnected()
        val toPoll = pids.ifEmpty { Mode01Pid.LIVE_DATA }
        _state.update { it.copy(livePolling = true) }
        liveJob = viewModelScope.launch {
            try {
                while (isActive) {
                    val cycleSnapshot = linkedMapOf<Mode01Pid, Double?>()
                    for (pid in toPoll) {
                        if (!isActive) break
                        val value = ioLock.withLock {
                            runCatching { Mode01Decoder.decode(pid, s.send(pid.command)) }.getOrNull()
                        }
                        cycleSnapshot[pid] = value
                        _state.update { st ->
                            val prev = st.liveHistory[pid].orEmpty()
                            val nextHist = if (value != null) (prev + value).takeLast(60) else prev
                            st.copy(
                                liveValues = st.liveValues + (pid to value),
                                liveHistory = st.liveHistory + (pid to nextHist),
                            )
                        }
                    }
                    val v = ioLock.withLock { runCatching { s.readVoltage() }.getOrNull() }
                    if (v != null) _state.update { it.copy(voltage = v) }

                    if (_state.value.csvRecording && cycleSnapshot.isNotEmpty()) {
                        val ts = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).format(Date())
                        synchronized(csvRows) {
                            csvPids.addAll(cycleSnapshot.keys)
                            csvRows.add(ts to cycleSnapshot)
                        }
                        _state.update { it.copy(csvSampleCount = csvRows.size) }
                    }
                    delay(150)
                }
            } finally {
                _state.update { it.copy(livePolling = false) }
            }
        }
    }

    fun stopLivePolling() {
        liveJob?.cancel()
        liveJob = null
        _state.update { it.copy(livePolling = false) }
    }

    fun startCsvRecording() {
        synchronized(csvRows) {
            csvRows.clear()
            csvPids.clear()
        }
        _state.update { it.copy(csvRecording = true, csvSampleCount = 0, csvStatusMessage = "Recording trip CSV...") }
    }

    fun stopCsvRecording() {
        _state.update { it.copy(csvRecording = false, csvStatusMessage = "Stopped (" + csvRows.size + " rows ready to save or share)") }
    }

    private fun buildCsvText(): String {
        val cols: List<Mode01Pid>
        val rows: List<Pair<String, Map<Mode01Pid, Double?>>>
        synchronized(csvRows) {
            cols = csvPids.toList()
            rows = csvRows.toList()
        }
        val sb = StringBuilder()
        sb.append("timestamp")
        cols.forEach { pid ->
            sb.append(',').append('"').append(pid.label)
            if (pid.unit.isNotBlank()) sb.append(" (").append(pid.unit).append(')')
            sb.append('"')
        }
        sb.append('\n')
        for ((ts, map) in rows) {
            sb.append(ts)
            for (pid in cols) {
                sb.append(',')
                val v = map[pid]
                if (v != null) sb.append(pid.formatValue(v))
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    fun saveCsvToDownloads() {
        if (csvRows.isEmpty()) {
            _state.update { it.copy(csvStatusMessage = "No samples recorded yet") }
            return
        }
        viewModelScope.launch {
            val resultMsg = withContext(Dispatchers.IO) {
                runCatching {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    val filename = "open-obd2-trip-" + stamp + ".csv"
                    val csv = buildCsvText()
                    val resolver = getApplication<Application>().contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, filename)
                        put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/OpenOBD2")
                    }
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("Could not create Downloads file")
                    resolver.openOutputStream(uri)?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                        ?: error("Could not write Downloads file")
                    "Saved Downloads/OpenOBD2/" + filename
                }.getOrElse { "Save failed: " + it.message }
            }
            _state.update { it.copy(csvStatusMessage = resultMsg) }
        }
    }

    fun createShareCsvFile(): File? {
        if (csvRows.isEmpty()) return null
        return runCatching {
            val dir = File(getApplication<Application>().cacheDir, "logs").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val file = File(dir, "open-obd2-trip-" + stamp + ".csv")
            file.writeText(buildCsvText(), Charsets.UTF_8)
            file
        }.getOrNull()
    }

    // ---- Terminal -----------------------------------------------------------

    fun sendTerminal(command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        val t = transport ?: return notConnected()
        viewModelScope.launch {
            appendTerminal(TerminalLine("> " + cmd.uppercase(Locale.US), true))
            val response = ioLock.withLock {
                runCatching { t.sendCommand(cmd) }.getOrElse { "ERROR: " + it.message }
            }
            val lines = Elm327Session.cleanResponse(response, cmd)
            appendTerminal(TerminalLine(if (lines.isEmpty()) "(no response)" else lines.joinToString("\n"), false))
        }
    }

    fun clearTerminal() = _state.update { it.copy(terminal = emptyList()) }

    private fun appendTerminal(line: TerminalLine) =
        _state.update { it.copy(terminal = (it.terminal + line).takeLast(300)) }

    private fun notConnected() {
        _state.update { it.copy(statusMessage = "Connect to an adapter first (Connect tab)") }
    }

    override fun onCleared() {
        liveJob?.cancel()
        super.onCleared()
    }
}
