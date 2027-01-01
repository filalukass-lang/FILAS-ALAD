package com.alad.app.presentation.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alad.app.core.diagnostics.VoxoLatencyDiagnostics
import com.alad.app.core.diagnostics.VoxoLatencySnapshot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onExport: () -> Unit
) {
    val metrics by VoxoLatencyDiagnostics.snapshot.collectAsState()
    val scroll = rememberScrollState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Diagnostika zpoždění") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zpět")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scroll)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(metrics.statusMessage, style = MaterialTheme.typography.bodyMedium)
            Text(
                "Ukládají se jen časy, počty a velikosti front. Zvuk, titulky ani API klíč se nezaznamenávají.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onStart, enabled = !metrics.isRunning) { Text("Spustit měření") }
                OutlinedButton(onClick = onStop, enabled = metrics.isRunning) { Text("Zastavit") }
            }
            Button(
                onClick = onExport,
                enabled = !metrics.isRunning && metrics.capturedFrames > 0L,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Uložit diagnostiku jako soubor")
            }

            MetricCard("Vstupní zvuk") {
                MetricRow("Zachycené rámce", metrics.capturedFrames.toString())
                MetricRow("Odeslané do Gemini", metrics.inputFramesSent.toString())
                MetricRow("Nedoručené rámce", metrics.inputFramesDropped.toString())
                MetricRow("Čekající rámce", metrics.inputQueueChunks.toString())
                MetricRow("Maximum čekání ve vstupní frontě", "${metrics.maxInputQueueWaitMs} ms")
            }
            MetricCard("Gemini – první odpověď") {
                MetricRow("První text", metrics.firstTextLatencyMs.asMillis())
                MetricRow("První zvuk", metrics.firstAudioLatencyMs.asMillis())
                MetricRow("Textové aktualizace", metrics.outputTextUpdates.toString())
                MetricRow("Přijaté zvukové díly", metrics.outputAudioParts.toString())
                MetricRow("Maximum WebSocket fronty", "${metrics.websocketQueueHighWaterBytes} B")
            }
            MetricCard("Fronta dekódování") {
                MetricRow("Čekající díly", metrics.decodeQueueParts.toString())
                MetricRow("Čekající zvuk (odhad)", "${metrics.decodeQueueDurationMs} ms")
                MetricRow("Maximum čekajícího zvuku", "${metrics.decodeQueueHighWaterMs} ms")
                MetricRow("Odmítnuté díly", metrics.decodeQueueRejected.toString())
                MetricRow("Dekódovaná PCM data", "${metrics.decodedAudioBytes} B")
            }
            MetricCard("Přehrávač / AudioTrack") {
                MetricRow("Díly ve frontě", metrics.playerQueueParts.toString())
                MetricRow("Čekající zvuk", "${metrics.playerQueueDurationMs} ms")
                MetricRow("Maximum čekajícího zvuku", "${metrics.playerQueueHighWaterMs} ms")
                MetricRow("Zápisy do AudioTrack", metrics.playerChunksWritten.toString())
                MetricRow("Přijaté PCM bajty", metrics.audioTrackBytesWritten.toString())
                MetricRow("Nejdelší volání zápisu", "${metrics.audioTrackWriteMaxMs} ms")
            }
            if (metrics.logEventsDropped > 0L) {
                Text(
                    "Pozor: diagnostický zapisovač nestihl uložit ${metrics.logEventsDropped} událostí.",
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                "Test: spusť měření, připoj online dabing, pusť YouTube na 3–5 minut, potom zastav měření a ulož soubor.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun MetricCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun Long?.asMillis(): String = this?.let { "$it ms" } ?: "zatím není k dispozici"
