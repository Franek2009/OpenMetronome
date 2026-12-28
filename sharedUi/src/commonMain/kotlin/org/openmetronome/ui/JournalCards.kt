package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.openmetronome.data.dailyPracticeDuration
import org.openmetronome.domain.model.*

fun statisticsDuration(ms: Long, unitSpace: String = " "): String {
    fun quantity(value: Long, unit: String) = "$value$unitSpace$unit"
    return when {
        ms >= 3_600_000 -> "${quantity(ms / 3_600_000, "h")} ${quantity((ms / 60_000) % 60, "min")}"
        ms >= 60_000 -> "${quantity(ms / 60_000, "min")} ${quantity((ms / 1000) % 60, "s")}"
        else -> quantity(ms / 1000, "s")
    }
}

@Composable
fun DurationSummaryCard(label: String, durationMs: Long?, modifier: Modifier = Modifier, detail: String? = null) {
    val value = durationMs?.let { statisticsDuration(it, unitSpace = "\u00A0") } ?: "—"
    SummaryCard(label, value, modifier, detail)
}

@Composable
fun SummaryCard(label: String, value: String, modifier: Modifier = Modifier, detail: String? = null) {
    Card(modifier) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        detail?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    } }
}

@Composable
fun QuickActivities(choose: (Int) -> Unit) {
    Text("Szybki wpis · ćwiczenia", style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(15, 30, 45, 60).forEach { amount ->
            FilledTonalButton({ choose(amount) }, shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = 8.dp)) { Text("$amount min") }
        }
    }
}

@Composable
fun JournalActivityCard(activity: MusicActivity, date: String, edit: () -> Unit, delete: () -> Unit,
    complete: (() -> Unit)? = null) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(activity.details.kind.label(), style = MaterialTheme.typography.titleMedium)
            Text(date)
            Text(dailyPracticeDuration(activity.details.timerDurationMs))
            if (activity.details.source == MusicActivitySource.FIT && activity.details.intervals.isEmpty()) {
                Text("Podsumowanie FIT • poza łącznym czasem ćwiczeń")
            }
            activity.details.instrument?.let { Text(it) }
            activity.details.note?.let { Text(it) }
            Row {
                if (activity.details.source == MusicActivitySource.FIT) {
                    TextButton({ edit() }) { Text("Edytuj") }
                    if (activity.details.intervals.isEmpty() && complete != null) {
                        TextButton(complete) { Text("Uzupełnij przedziały") }
                    }
                }
                if (activity.details.source == MusicActivitySource.MANUAL && activity.details.intervals.size == 1 && activity.details.timerDurationMs % 1000L == 0L && activity.details.startAt % 1000L == 0L) TextButton({ edit() }) { Text("Edytuj") }
                TextButton({ delete() }) { Text("Usuń") }
            }
        }
    }
}
