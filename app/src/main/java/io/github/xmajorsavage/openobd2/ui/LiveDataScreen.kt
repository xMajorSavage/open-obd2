package io.github.xmajorsavage.openobd2.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.xmajorsavage.openobd2.ObdUiState
import io.github.xmajorsavage.openobd2.ObdViewModel
import io.github.xmajorsavage.openobd2.protocol.Mode01Pid

@Composable
fun LiveDataScreen(vm: ObdViewModel, state: ObdUiState) {
    DisposableEffect(Unit) {
        onDispose { vm.stopLivePolling() }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Live Data", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (!state.isConnected) Text("Not connected. Connect on the Connect tab first (the Mock Simulator works too).")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.livePolling) {
                OutlinedButton(onClick = { vm.stopLivePolling() }) { Text("Stop") }
            } else {
                Button(onClick = { vm.startLivePolling() }, enabled = state.isConnected) { Text("Start live data") }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(Mode01Pid.LIVE_DATA) { pid ->
                val value = state.liveValues[pid]
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(pid.label, style = MaterialTheme.typography.labelLarge)
                        val text = when {
                            value == null -> "-"
                            pid.decimals == 0 -> "%.0f".format(value)
                            else -> ("%.${pid.decimals}f").format(value)
                        }
                        Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(pid.unit, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Adapter voltage (ATRV)", style = MaterialTheme.typography.labelLarge)
                        Text(state.voltage?.let { "%.1f".format(it) } ?: "-", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("V", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
