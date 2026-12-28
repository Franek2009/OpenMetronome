package org.openmetronome.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.time.Instant
import org.openmetronome.data.*

@Composable
fun PracticeAnalysisPanel(value: PracticeAnalysis) {
    Text("Analiza zaliczonych sesji", style = MaterialTheme.typography.titleLarge)
    Text("Znany przebieg: ${dailyPracticeDuration(value.knownMs)}")
    Text("Bez pełnego przebiegu: ${dailyPracticeDuration(value.unknownMs)}")
    if (value.knownMs == 0L) { Text("Szczegółowa analiza pojawi się po zapisaniu nowych sesji."); return }
    Text("Tempo wynikowe", style = MaterialTheme.typography.titleMedium)
    value.tempoMs.forEach { (label, ms) -> Text("$label: ${dailyPracticeDuration(ms)}") }
    Text("Metrum", style = MaterialTheme.typography.titleMedium)
    value.meterMs.forEach { (label, ms) -> Text("$label: ${dailyPracticeDuration(ms)}") }
    Text("Z włączonym treningiem ciszy: ${dailyPracticeDuration(value.trainingMs)}")
    Text("Z włączoną rampą: ${dailyPracticeDuration(value.rampMs)}")
}

@Composable
fun PracticeBarChart(bars: List<PracticeChartBar>, unit: String) {
    val max = bars.maxOfOrNull { it.durationMs }?.coerceAtLeast(1) ?: 1
    val primary = MaterialTheme.colorScheme.primary
    val quiet = MaterialTheme.colorScheme.surfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription =
            bars.joinToString(", ") { "${it.label}: ${it.durationMs / 60000} minut" } }) {
            val gap = if (bars.size > 20) 2.dp.toPx() else 4.dp.toPx()
            val width = (size.width - gap * (bars.size - 1)) / bars.size
            bars.forEachIndexed { index, bar ->
                val fraction = bar.durationMs.toFloat() / max.toFloat()
                val height = if (bar.durationMs == 0L) 3.dp.toPx() else (size.height * fraction).coerceAtLeast(6.dp.toPx())
                drawRoundRect(if (bar.durationMs == 0L) quiet else primary,
                    topLeft = androidx.compose.ui.geometry.Offset(index * (width + gap), size.height - height),
                    size = androidx.compose.ui.geometry.Size(width, height), cornerRadius = CornerRadius(4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(bars.firstOrNull()?.label.orEmpty(), style = MaterialTheme.typography.labelSmall)
            Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(bars.lastOrNull()?.label.orEmpty(), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun GroupingPreviewDialog(before: List<PracticeGroup>, after: List<PracticeGroup>, resetCount: Int,
    close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("Potwierdź zmianę grupowania") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Przed")
            before.forEach { Text("${it.playbackIds.size} odtw. · ${dailyPracticeDuration(it.playbackMs)} · ${Instant.fromEpochMilliseconds(it.startedAt)}") }
            Text("Po")
            after.forEach { Text("${it.playbackIds.size} odtw. · ${dailyPracticeDuration(it.playbackMs)} · ${Instant.fromEpochMilliseconds(it.startedAt)}") }
            if (resetCount > 0) Text("Resetowane korekty: ${resetCount}")
        }
    }, confirmButton = { TextButton(confirm) { Text("Zastosuj") } }, dismissButton = { TextButton(close) { Text("Anuluj") } })
}
