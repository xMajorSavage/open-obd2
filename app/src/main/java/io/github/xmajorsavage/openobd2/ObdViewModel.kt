package io.github.xmajorsavage.openobd2

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.xmajorsavage.openobd2.protocol.DtcDatabase
import io.github.xmajorsavage.openobd2.protocol.DtcKind
import io.github.xmajorsavage.openobd2.protocol.DtcParser
import io.github.xmajorsavage.openobd2.protocol.Elm327Session
import io.github.xmajorsavage.openobd2.protocol.Mode01Decoder
import io.github.xmajorsavage.openobd2.protocol.Mode01Pid
import io.github.xmajorsavage.openobd2.protocol.ObdResponse
import io.github.xmajorsavage.openobd2.protocol.VinDecoder
import io.github.xmajorsavage.openobd2.profiles.VehicleProfile
import io.github.xmajorsavage.openobd2.profiles.VehicleProfileLoader
import io.github.xmajorsavage.openobd2.transport.BleTransport
import io.github.xmajorsavage.openobd2.transport.BluetoothClassicTransport
import io.github.xmajorsavage.openobd2.transport.ConnectionState
import io.github.xmajorsavage.openobd2.transport.MockElm327Transport
import io.github.xmajorsavage.openobd2.transport.ObdTransport
import io.github.xmajorsavage.openobd2.transport.WifiTcpTransport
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

data class FoundDevice(val name: String, val address: String, val device: BluetoothDevice)

data class DtcEntry(val code: String, val kind: DtcKind, val description: String)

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
    val dtcs: List<DtcEntry> = emptyList(),
    val dtcsRead: Boolean = false,
    val liveValues: Map<Mode01Pid, Double?> = emptyMap(),
    val livePolling: Boolean = false,
    val terminal: List<TerminalLine> = emptyList(),
    val bleDevices: List<FoundDevice> = emptyList(),
    val bleScanning: Boolean = false,
    val profiles: List<VehicleProfile> = emptyList(),
) {
    val isConnected: Boolean get() = connectionState == ConnectionState.CONNECTED
}

@SuppressLint("MissingPermission")
class ObdViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(ObdUiState())
    val state: StateFlow<ObdUiState> = _state.asStateFlow()

    private var transport: ObdTransport? = null
    private var session: Elm327Session? = null
    private var stateJob: Job? = null
    private var liveJob: Job? = null
    private val ioLock = Mutex()

    private val bluetoothManager: BluetoothManager?
        get() = getApplication<Application>().getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    init {
        loadProfiles()
    }

    private fun loadProfiles() {
        val assets = getApplication<Application>().assets
        val profiles = runCatching {
            assets.list("profiles").orEmpty().filter { it.endsWith(".json") }.sorted().map { name ->
                assets.open("profiles/" + name).bufferedReader().use { VehicleProfileLoader.parse(it.readText()) }
            }
        }.getOrDefault(emptyList())
        _state.update { it.copy(profiles = profiles) }
    }

    // ---- Device lists -------------------------------------------------------

    fun pairedClassicDevices(): List<FoundDevice> = runCatching {
        bluetoothManager?.adapter?.bondedDevices.orEmpty()
            .map { FoundDevice(it.name ?: "Unknown", it.address, it) }
            .sortedBy { it.name }
    }.getOrDefault(emptyList())

    fun bluetoothEnabled(): Boolean = bluetoothManager?.adapter?.isEnabled == true

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val d = result.device
            val name = result.scanRecord?.deviceName ?: runCatching { d.name }.getOrNull() ?: "(unnamed)"
            _state.update { s ->
                if (s.bleDevices.any { it.address == d.address }) s
                else s.copy(bleDevices = s.bleDevices + FoundDevice(name, d.address, d))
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

    fun connectMock() = connect(MockElm327Transport())

    fun connectClassic(found: FoundDevice) =
        connect(BluetoothClassicTransport(bluetoothManager?.adapter, found.device))

    fun connectBle(found: FoundDevice) {
        stopBleScan()
        connect(BleTransport(getApplication(), found.device))
    }

    fun connectWifi(host: String, port: Int) = connect(WifiTcpTransport(host.trim(), port))

    private fun connect(t: ObdTransport) {
        viewModelScope.launch {
            disconnectInternal()
            transport = t
            val s = Elm327Session(t)
            session = s
            _state.update {
                it.copy(
                    transportName = t.name,
                    statusMessage = "Connecting to " + t.name + "...",
                    busy = true,
                    dtcs = emptyList(),
                    dtcsRead = false,
                    liveValues = emptyMap(),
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
                        statusMessage = "Connected to " + t.name,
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

    // ---- Fault codes --------------------------------------------------------

    fun readDtcs() {
        val s = session ?: return notConnected()
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                val entries = mutableListOf<DtcEntry>()
                for (kind in listOf(DtcKind.STORED, DtcKind.PENDING, DtcKind.PERMANENT)) {
                    val r = ioLock.withLock { s.send(kind.command) }
                    if (r is ObdResponse.Ok) {
                        DtcParser.parse(r.lines, kind).forEach { code ->
                            entries += DtcEntry(code, kind, DtcDatabase.lookup(code).description)
                        }
                    }
                }
                _state.update { it.copy(dtcs = entries, dtcsRead = true, statusMessage = "Read " + entries.size + " fault code(s)") }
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
                val msg = if (r is ObdResponse.Ok) "Fault codes cleared" else "Clear failed: " + (r as ObdResponse.Error).error.message
                _state.update { it.copy(statusMessage = msg) }
                readDtcs()
            } catch (e: Exception) {
                _state.update { it.copy(statusMessage = e.message ?: "Clearing fault codes failed") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    // ---- Live data ----------------------------------------------------------

    fun startLivePolling() {
        if (liveJob?.isActive == true) return
        val s = session ?: return notConnected()
        _state.update { it.copy(livePolling = true) }
        liveJob = viewModelScope.launch {
            try {
                while (isActive) {
                    for (pid in Mode01Pid.LIVE_DATA) {
                        val value = ioLock.withLock {
                            runCatching { Mode01Decoder.decode(pid, s.send(pid.command)) }.getOrNull()
                        }
                        _state.update { it.copy(liveValues = it.liveValues + (pid to value)) }
                    }
                    val v = ioLock.withLock { runCatching { s.readVoltage() }.getOrNull() }
                    if (v != null) _state.update { it.copy(voltage = v) }
                    delay(200)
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

    // ---- Terminal -----------------------------------------------------------

    fun sendTerminal(command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        val t = transport ?: return notConnected()
        viewModelScope.launch {
            appendTerminal(TerminalLine("> " + cmd.uppercase(), true))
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
