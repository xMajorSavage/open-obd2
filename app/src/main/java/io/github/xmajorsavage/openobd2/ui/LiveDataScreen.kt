package io.github.xmajorsavage.openobd2.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.xmajorsavage.openobd2.ObdUiState
import io.github.xmajorsavage.openobd2.ObdViewModel
import io.github.xmajorsavage.openobd2.protocol.Mode01Pid
import io.github.xmajorsavage.openobd2.protocol.PidCategory

@Composable
fun LiveDataScreen(vm: ObdViewModel, state: ObdUiState) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("STARRED") } // "STARRED", "ALL", or PidCategory.name
    var expandedPid by remember { mutableStateOf<Mode01Pid?>(null) }

    DisposableEffect(Unit) {
        onDispose { vm.stopLivePolling() }
    }

    val visiblePids = remember(state.supportedPids, state.starredPids, selectedFilter, query) {
        val base = when (selectedFilter) {
            "STARRED" -> state.supportedPids.filter { it in state.starredPids }.ifEmpty { state.supportedPids.take(7) }
            "ALL" -> state.supportedPids
            else -> state.supportedPids.filter { it.category.name == selectedFilter }
        }
        val q = query.trim()
        if (q.isEmpty()) base else base.filter { it.label.contains(q, ignoreCase = true) || it.command.contains(q, ignoreCase = true) }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Live Data", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    state.supportedPids.size.toString() + " supported sensors · showing " + visiblePids.size,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(
                onClick = { vm.rediscoverPids() },
                enabled = state.isConnected && !state.busy,
            ) { Text("Re-scan") }
        }

        if (!state.isConnected) {
            Text("Not connected. Connect on the Connect tab first (Mock Simulator works too).", style = MaterialTheme.typography.bodySmall)
        }

        // Start/Stop polling + CSV logging controls
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.livePolling) {
                OutlinedButton(onClick = { vm.stopLivePolling() }) { Text("Stop live") }
            } else {
                Button(
                    onClick = { vm.startLivePolling(visiblePids) },
                    enabled = state.isConnected && visiblePids.isNotEmpty(),
                ) { Text("Start (" + visiblePids.size + ")") }
            }

            if (state.csvRecording) {
                OutlinedButton(onClick = { vm.stopCsvRecording() }) {
                    Text("Stop CSV (" + state.csvSampleCount + ")")
                }
            } else {
                OutlinedButton(
                    onClick = { vm.startCsvRecording() },
                    enabled = state.isConnected,
                ) { Text("Record CSV") }
            }

            if (state.csvSampleCount > 0 && !state.csvRecording) {
                OutlinedButton(onClick = { vm.saveCsvToDownloads() }) { Text("Save CSV") }
                OutlinedButton(onClick = {
                    val file = vm.createShareCsvFile() ?: return@OutlinedButton
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "Open OBD2 Trip Log")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share CSV trip log"))
                }) { Text("Share") }
            }
        }

        state.csvStatusMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        // Search bar
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search sensors (RPM, trim, MAF, oil...)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Category & Starred filter chips
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = selectedFilter == "STARRED",
                onClick = { selectedFilter = "STARRED" },
                label = { Text("★ Starred") },
            )
            FilterChip(
                selected = selectedFilter == "ALL",
                onClick = { selectedFilter = "ALL" },
                label = { Text("All (" + state.supportedPids.size + ")") },
            )
            PidCategory.entries.forEach { cat ->
                val count = state.supportedPids.count { it.category == cat }
                if (count > 0) {
                    FilterChip(
                        selected = selectedFilter == cat.name,
                        onClick = { selectedFilter = cat.name },
                        label = { Text(cat.label + " (" + count + ")") },
                    )
                }
            }
        }

        // Live sensor cards with sparklines
        LazyVerticalGrid(
            columns = GridCells.Adaptive(155.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(visiblePids, key = { it.pid }) { pid ->
                val value = state.liveValues[pid]
                val history = state.liveHistory[pid].orEmpty()
                val starred = pid in state.starredPids
                val lineColor = MaterialTheme.colorScheme.primary

                Card(
                    Modifier
                        .fillMaxWidth()
                        .clickable { expandedPid = pid },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pid.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { vm.toggleStar(pid) },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                    contentDescription = "Star",
                                    tint = if (starred) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                pid.formatValue(value),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                            )
                            if (pid.unit.isNotBlank()) {
                                Text(pid.unit, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        SparklineChart(
                            values = history,
                            lineColor = lineColor,
                            modifier = Modifier.fillMaxWidth().height(34.dp),
                        )
                    }
                }
            }
        }
    }

    // Expanded live chart dialog with Min / Avg / Max
    expandedPid?.let { pid ->
        val history = state.liveHistory[pid].orEmpty()
        val current = state.liveValues[pid]
        val lineColor = MaterialTheme.colorScheme.primary
        AlertDialog(
            onDismissRequest = { expandedPid = null },
            title = { Text(pid.label + " (" + pid.command + ")") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        pid.formatValue(current) + (if (pid.unit.isNotBlank()) " " + pid.unit else ""),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    SparklineChart(
                        values = history,
                        lineColor = lineColor,
                        strokeWidth = 5f,
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                    )
                    if (history.isNotEmpty()) {
                        val min = history.min()
                        val avg = history.average()
                        val max = history.max()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Min: " + pid.formatValue(min), style = MaterialTheme.typography.bodySmall)
                            Text("Avg: " + pid.formatValue(avg), style = MaterialTheme.typography.bodySmall)
                            Text("Max: " + pid.formatValue(max), style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Samples: " + history.size, style = MaterialTheme.typography.labelSmall)
                    } else {
                        Text("Start live polling to record samples for this sensor.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { expandedPid = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun SparklineChart(
    values: List<Double>,
    lineColor: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Float = 3.5f,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        // Subtle baseline
        drawLine(
            color = lineColor.copy(alpha = 0.18f),
            start = Offset(0f, h - 1f),
            end = Offset(w, h - 1f),
            strokeWidth = 1f,
        )
        if (values.size < 2) return@Canvas
        val min = values.min()
        val max = values.max()
        val range = (max - min).takeIf { it > 1e-6 } ?: 1.0
        val pad = 4f
        val usableH = (h - pad * 2).coerceAtLeast(1f)
        val stepX = w / (values.size - 1).toFloat()

        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = ((v - min) / range).toFloat()
            val y = pad + usableH * (1f - norm)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
