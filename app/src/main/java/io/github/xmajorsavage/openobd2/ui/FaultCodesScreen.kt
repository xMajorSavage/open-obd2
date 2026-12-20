package io.github.xmajorsavage.openobd2.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.xmajorsavage.openobd2.ObdUiState
import io.github.xmajorsavage.openobd2.ObdViewModel

@Composable
fun FaultCodesScreen(vm: ObdViewModel, state: ObdUiState) {
    var confirmClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Fault Codes", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (!state.isConnected) Text("Not connected. Connect on the Connect tab first (the Mock Simulator works too).")
        Text(state.statusMessage, style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.readDtcs() }, enabled = state.isConnected && !state.busy) { Text("Read codes") }
            OutlinedButton(onClick = { confirmClear = true }, enabled = state.isConnected && !state.busy) { Text("Clear codes") }
        }

        if (state.dtcsRead && state.dtcs.isEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Text("No stored, pending or permanent fault codes reported.", Modifier.padding(16.dp))
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.dtcs) { dtc ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(dtc.code, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                            Text(dtc.kind.label, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(dtc.description)
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear fault codes?") },
            text = { Text("This clears stored and pending codes, turns off the check-engine light and resets readiness monitors. The codes may come back if the fault is still there. Note the codes down first.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    vm.clearDtcs()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}
