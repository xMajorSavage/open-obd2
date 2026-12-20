package io.github.xmajorsavage.openobd2.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.xmajorsavage.openobd2.ObdUiState
import io.github.xmajorsavage.openobd2.ObdViewModel
import io.github.xmajorsavage.openobd2.protocol.DtcDatabase
import io.github.xmajorsavage.openobd2.protocol.DtcSeverity
import io.github.xmajorsavage.openobd2.protocol.EcuTarget
import io.github.xmajorsavage.openobd2.protocol.UdsDtcScanResult

@Composable
fun FaultCodesScreen(vm: ObdViewModel, state: ObdUiState) {
    var section by remember { mutableIntStateOf(0) }
    var confirmClearObd by remember { mutableStateOf(false) }
    var confirmClearEcu by remember { mutableStateOf<EcuTarget?>(null) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            Text("Faults & Diagnostics", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            if (!state.isConnected) {
                Text("Not connected. Connect on the Connect tab first (Mock Simulator works too).", style = MaterialTheme.typography.bodySmall)
            } else {
                Text(state.statusMessage, style = MaterialTheme.typography.bodySmall)
            }
        }

        TabRow(selectedTabIndex = section) {
            Tab(selected = section == 0, onClick = { section = 0 }, text = { Text("OBD-II", maxLines = 1) })
            Tab(selected = section == 1, onClick = { section = 1 }, text = { Text("Full Scan", maxLines = 1) })
            Tab(selected = section == 2, onClick = { section = 2 }, text = { Text("Freeze & MOT", maxLines = 1) })
        }

        when (section) {
            0 -> ObdDtcsSection(vm, state, onRequestClear = { confirmClearObd = true })
            1 -> UdsFullScanSection(vm, state, onRequestClearEcu = { confirmClearEcu = it })
            2 -> FreezeAndReadinessSection(vm, state)
        }
    }

    if (confirmClearObd) {
        AlertDialog(
            onDismissRequest = { confirmClearObd = false },
            title = { Text("Clear OBD-II fault codes?") },
            text = { Text("This clears stored and pending OBD-II codes (Mode 04), turns off the check-engine light and resets MOT readiness monitors. Permanent codes clear automatically only after the car verifies the repair.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearObd = false
                    vm.clearDtcs()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClearObd = false }) { Text("Cancel") } },
        )
    }

    confirmClearEcu?.let { ecu ->
        AlertDialog(
            onDismissRequest = { confirmClearEcu = null },
            title = { Text("Clear " + ecu.id + " (" + ecu.name + ")?") },
            text = { Text("Sends UDS Service 14 FF FF FF directly to " + ecu.id + " (CAN " + ecu.requestId + "). Note: on 2021+ Dacia/Renault models, protected modules may return NRC 0x33 if blocked by the Security Gateway (SGW).") },
            confirmButton = {
                TextButton(onClick = {
                    val target = ecu
                    confirmClearEcu = null
                    vm.clearUdsModule(target)
                }) { Text("Clear module") }
            },
            dismissButton = { TextButton(onClick = { confirmClearEcu = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ObdDtcsSection(vm: ObdViewModel, state: ObdUiState, onRequestClear: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.readDtcs() }, enabled = state.isConnected && !state.busy) {
                    Text("Read codes")
                }
                OutlinedButton(onClick = onRequestClear, enabled = state.isConnected && !state.busy) {
                    Text("Clear codes")
                }
            }
        }

        if (state.dtcsRead && state.dtcs.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Text("No stored, pending or permanent OBD-II fault codes reported.", Modifier.padding(16.dp))
                }
            }
        }

        items(state.dtcs) { dtc ->
            val cardColor = when (dtc.info.severity) {
                DtcSeverity.HIGH -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = cardColor)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            dtc.code,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(dtc.kind.label, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        Text("· " + dtc.info.system, style = MaterialTheme.typography.bodySmall)
                        dtc.info.make?.let { Text("· " + it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium) }
                    }
                    Text(dtc.info.description)
                    Text(
                        "Severity: " + dtc.info.severity.label + (if (dtc.info.generic) " · Generic SAE" else " · Manufacturer"),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UdsFullScanSection(
    vm: ObdViewModel,
    state: ObdUiState,
    onRequestClearEcu: (EcuTarget) -> Unit,
) {
    val selectedProfile = state.profiles.firstOrNull { it.id == state.selectedProfileId } ?: state.profiles.firstOrNull()

    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("Pick a vehicle profile to scan every ECU via UDS Service 19 02 FF:", style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.profiles.forEach { p ->
                    FilterChip(
                        selected = p.id == selectedProfile?.id,
                        onClick = { vm.selectProfile(p.id) },
                        label = { Text(p.make + " " + p.model) },
                    )
                }
            }
            if (selectedProfile != null) {
                Button(
                    onClick = { vm.scanAllModules(selectedProfile) },
                    enabled = state.isConnected && !state.busy,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text("Scan All Modules (" + selectedProfile.ecus.size + " ECUs)")
                }
            }
        }

        state.udsScanProgress?.let { prog ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Scanning " + prog.profileName + "...", fontWeight = FontWeight.SemiBold)
                        Text("Module " + (prog.completed + 1) + " of " + prog.total + ": " + prog.currentEcu)
                        LinearProgressIndicator(
                            progress = { if (prog.total > 0) prog.completed.toFloat() / prog.total else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        state.udsBannerMessage?.let { msg ->
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.udsBannerIsSgw) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (state.udsBannerIsSgw) {
                            Text("Security Gateway (SGW) Blocked Clear", fontWeight = FontWeight.Bold)
                        }
                        Text(msg)
                    }
                }
            }
        }

        items(state.udsResults) { result ->
            when (result) {
                is UdsDtcScanResult.Ok -> {
                    val hasFaults = result.dtcs.isNotEmpty()
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = if (hasFaults) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        result.ecu.id + " · " + result.ecu.name,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        "CAN " + result.ecu.requestId + "/" + (result.ecu.responseId ?: "?") +
                                            (result.ecu.bus?.let { " · " + it } ?: "") +
                                            " · " + result.dtcs.size + " fault(s)",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                if (hasFaults) {
                                    Spacer(Modifier.width(8.dp))
                                    OutlinedButton(
                                        onClick = { onRequestClearEcu(result.ecu) },
                                        enabled = state.isConnected && !state.busy,
                                    ) { Text("Clear") }
                                }
                            }
                            if (!hasFaults) {
                                Text("No faults stored in this module.", style = MaterialTheme.typography.bodySmall)
                            }
                            result.dtcs.forEach { d ->
                                HorizontalDivider()
                                val info = DtcDatabase.lookup(d.code, selectedProfile?.make)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(d.fullCode, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                    val flags = d.status.flags().joinToString(" · ")
                                    if (flags.isNotEmpty()) {
                                        Text(flags, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Text(info.description, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                is UdsDtcScanResult.NegativeResponse -> {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(result.ecu.id + " · " + result.ecu.name, fontWeight = FontWeight.SemiBold)
                            Text(result.message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                is UdsDtcScanResult.NoResponse -> {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(result.ecu.id + " · " + result.ecu.name + " (no response)", fontWeight = FontWeight.Medium)
                            Text(result.reason, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FreezeAndReadinessSection(vm: ObdViewModel, state: ObdUiState) {
    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Button(
                onClick = { vm.readFreezeFrameAndReadiness() },
                enabled = state.isConnected && !state.busy,
            ) { Text("Read Freeze Frame & MOT Readiness") }
        }

        state.readiness?.let { r ->
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (r.milOn) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.primaryContainer,
                    ),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Emissions / MOT Readiness (Mode 01 PID 01)", fontWeight = FontWeight.Bold)
                        Text(r.summary, style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (r.isDiesel) "Engine type: Compression ignition (Diesel)" else "Engine type: Spark ignition (Petrol)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            r.monitors.filter { it.supported }.forEach { m ->
                                val prefix = if (m.complete) "✓ " else "⏳ "
                                AssistChip(onClick = {}, label = { Text(prefix + m.name) })
                            }
                        }
                    }
                }
            }
        }

        if (state.freezeFrameRead) {
            val ff = state.freezeFrame
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Freeze Frame Snapshot (Mode 02)", fontWeight = FontWeight.Bold)
                        if (ff == null || ff.isEmpty) {
                            Text("No Freeze Frame stored (ECU only captures a snapshot when a fault code triggers).")
                        } else {
                            ff.triggeringDtc?.let { code ->
                                val info = DtcDatabase.lookup(code)
                                Text(
                                    "Triggered by: " + code + " — " + info.description,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            HorizontalDivider()
                            ff.items.forEach { item ->
                                Row(Modifier.fillMaxWidth()) {
                                    Text(item.pid.label, Modifier.weight(1f))
                                    Text(
                                        item.pid.formatValue(item.value) + " " + item.pid.unit,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
