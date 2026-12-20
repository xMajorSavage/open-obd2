package io.github.xmajorsavage.openobd2.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.xmajorsavage.openobd2.ObdUiState
import io.github.xmajorsavage.openobd2.ObdViewModel
import io.github.xmajorsavage.openobd2.transport.ConnectionState
import io.github.xmajorsavage.openobd2.transport.WifiTcpTransport

@Composable
fun ConnectScreen(vm: ObdViewModel, state: ObdUiState) {
    var permissionTick by remember { mutableStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionTick++
    }
    val btPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    var host by remember { mutableStateOf(WifiTcpTransport.DEFAULT_HOST) }
    var port by remember { mutableStateOf(WifiTcpTransport.DEFAULT_PORT.toString()) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Open OBD2", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        // One-tap reconnect card for the last-used adapter
        val last = state.lastAdapter
        if (!state.isConnected && last != null) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Last adapter", style = MaterialTheme.typography.labelMedium)
                        Text(last.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { vm.reconnectLast() },
                        enabled = !state.busy,
                    ) { Text("Reconnect") }
                }
            }
        }

        // Status card
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = when (state.connectionState) {
                    ConnectionState.CONNECTED -> MaterialTheme.colorScheme.primaryContainer
                    ConnectionState.ERROR -> MaterialTheme.colorScheme.errorContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
            ),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Status: " + state.connectionState.name.lowercase().replaceFirstChar { it.uppercase() },
                    fontWeight = FontWeight.SemiBold,
                )
                Text(state.statusMessage)
                state.transportName?.let { Text("Adapter: " + it) }
                state.adapterId?.let { Text("Adapter ID: " + it) }
                state.protocol?.let { Text("Protocol: " + it) }
                Text("Battery voltage: " + (state.voltage?.let { "%.1f V".format(it) } ?: "-"))
                state.vin?.let { Text("VIN: " + it) }
                if (state.pidDiscoveryDone && state.isConnected) {
                    Text("Discovered live sensors: " + state.supportedPids.size)
                }
                if (state.isConnected) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.refreshVoltage() }) { Text("Refresh voltage") }
                        Button(onClick = { vm.disconnect() }) { Text("Disconnect") }
                    }
                }
            }
        }

        // Bluetooth Classic (prioritised with OBD2 devices sorted to top)
        SectionCard("Bluetooth Classic (paired)") {
            OutlinedButton(onClick = { permissionLauncher.launch(btPermissions) }) {
                Text("Grant Bluetooth permission / refresh")
            }
            val paired = remember(permissionTick, state.connectionState) { vm.pairedClassicDevices() }
            if (paired.isEmpty()) {
                Text("No paired devices found. Pair your adapter in Android Bluetooth settings first (PIN is often 1234 or 0000).")
            }
            paired.forEach { d ->
                HorizontalDivider()
                DeviceRow(d.name, d.address, likelyObd = d.likelyObd, enabled = !state.busy) {
                    vm.connectClassic(d)
                }
            }
        }

        // Mock simulator
        SectionCard("Mock Simulator") {
            Text("Try every feature without a car: 30+ auto-discovered sensors, live graphs, Freeze Frame, MOT Readiness, UDS multi-module scan and Renault SGW lock demo.")
            Button(onClick = { vm.connectMock() }, enabled = !state.busy) { Text("Connect to Mock Simulator") }
        }

        // BLE
        SectionCard("Bluetooth Low Energy (BLE)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        permissionLauncher.launch(btPermissions)
                        vm.startBleScan()
                    },
                    enabled = !state.bleScanning,
                ) { Text(if (state.bleScanning) "Scanning..." else "Scan for BLE adapters") }
                if (state.bleScanning) OutlinedButton(onClick = { vm.stopBleScan() }) { Text("Stop") }
            }
            state.bleDevices.forEach { d ->
                HorizontalDivider()
                DeviceRow(d.name, d.address, likelyObd = d.likelyObd, enabled = !state.busy) {
                    vm.connectBle(d)
                }
            }
        }

        // Wi-Fi
        SectionCard("Wi-Fi adapter") {
            Text("Join the adapter's Wi-Fi network in Android settings, then connect here.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("IP address") },
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { c -> c.isDigit() } },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Button(
                onClick = { vm.connectWifi(host, port.toIntOrNull() ?: WifiTcpTransport.DEFAULT_PORT) },
                enabled = !state.busy && host.isNotBlank(),
            ) { Text("Connect over Wi-Fi") }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun DeviceRow(
    name: String,
    address: String,
    likelyObd: Boolean,
    enabled: Boolean,
    onConnect: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, fontWeight = FontWeight.Medium)
                if (likelyObd) {
                    AssistChip(onClick = onConnect, label = { Text("OBD2") })
                }
            }
            Text(address, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onConnect, enabled = enabled) { Text("Connect") }
    }
}
