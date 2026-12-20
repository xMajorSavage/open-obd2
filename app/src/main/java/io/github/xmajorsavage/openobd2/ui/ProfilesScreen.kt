package io.github.xmajorsavage.openobd2.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.xmajorsavage.openobd2.ObdUiState
import io.github.xmajorsavage.openobd2.profiles.VehicleProfile

@Composable
fun ProfilesScreen(state: ObdUiState) {
    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Vehicle Profiles", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Community JSON profiles bundled with the app. Add your car by contributing a profile on GitHub.")
        }
        if (state.profiles.isEmpty()) item { Text("No profiles bundled.") }
        items(state.profiles) { p -> ProfileCard(p) }
    }
}

@Composable
private fun ProfileCard(p: VehicleProfile) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(p.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(listOfNotNull(p.years.takeIf { it.isNotEmpty() }?.let { "Years: " + it.min() + "-" + it.max() }, p.platform?.let { "Platform: " + it }).joinToString("  |  "))
            p.summary?.let { Text(it) }

            p.warnings.forEach { w ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text("Warning: " + w, Modifier.padding(12.dp), fontWeight = FontWeight.Medium)
                }
            }

            if (p.buses.isNotEmpty()) {
                Text("Buses", fontWeight = FontWeight.SemiBold)
                p.buses.forEach { b ->
                    Text(
                        "- " + b.name + " " + b.speedKbps + " kbps" + (b.pins?.let { ", pins " + it } ?: "") +
                            (if (b.reachableWithBasicElm327) "" else " (not reachable with a basic ELM327)") +
                            (b.notes?.let { ": " + it } ?: ""),
                    )
                }
            }

            p.notes.forEach { Text("- " + it) }

            HorizontalDivider()
            Text("Modules", fontWeight = FontWeight.SemiBold)
            p.ecus.forEach { ecu ->
                Column {
                    Text(
                        ecu.id + " - " + ecu.name + (ecu.bus?.let { " [" + it + "]" } ?: "") +
                            (ecu.requestId?.let { "  " + it + "/" + (ecu.responseId ?: "?") } ?: ""),
                        fontFamily = FontFamily.Monospace,
                    )
                    ecu.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    ecu.pids.forEach { pid ->
                        Text(
                            "    " + pid.command + "  " + pid.name + "  = " + pid.formula + " " + pid.unit +
                                (if (pid.experimental) "  (experimental)" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }
}
