package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.coroutines.*
import org.openmetronome.data.*

internal fun nowMs() = Clock.System.now().toEpochMilliseconds()

@Composable
internal fun rememberGroups(rows: List<PlaybackSummary>?, grouping: JournalGrouping?, active: Boolean,
    failed: () -> Unit): PracticeGroupingSummary? {
    var result by remember(rows, grouping) { mutableStateOf<PracticeGroupingSummary?>(null) }
    LaunchedEffect(rows, grouping, active) {
        if (rows == null || grouping == null || !active) return@LaunchedEffect
        while (true) {
            val now = nowMs()
            val summary = try {
                withContext(Dispatchers.Default) { grouping.summarize(rows, now) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed()
                return@LaunchedEffect
            }
            result = summary
            val deadline = summary.nextClosure(grouping.gap) ?: break
            if (deadline <= now) break
            delay((deadline - nowMs()).coerceAtLeast(1))
        }
    }
    return result
}

internal fun LazyListScope.groupedSessions(model: AppleJournal, rows: Map<String, PlaybackSummary>,
    settings: JournalGrouping, groups: List<PracticeGroup>, playing: Boolean) {
    val enabled = !model.groupingBusy && !model.sessionWriteFailed
    item {
        Text("Grupowanie sesji", Modifier.testTag("journal-grouping"), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PracticeGroupingGap.entries.forEach { gap ->
                FilterChip(settings.gap == gap, { model.saveGrouping(settings.copy(gap = gap)) },
                    enabled = enabled, label = { Text(gap.minutes?.let { "$it min" } ?: "Wyłączone") })
            }
        }
        if (settings.corrections.any { it.deletedAt == null }) {
            TextButton({ model.preview(PracticeGroupingChange.ResetAll) }, enabled = enabled) {
                Text("Resetuj korekty grupowania")
            }
        }
    }
    items(groups.size, key = { groups[groups.lastIndex - it].playbackIds.first() }) { reverse ->
        val index = groups.lastIndex - reverse
        val group = groups[index]
        val first = rows.getValue(group.playbackIds.first())
        var expanded by remember { mutableStateOf(false) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                TextButton({ expanded = !expanded }) {
                    Text("${journalDate(first.startedAt, first.zoneId)} · ${group.playbackIds.size} odtw.")
                }
                Text("Odtwarzanie · ${dailyPracticeDuration(group.playbackMs)}")
                Text("Rozpiętość · ${dailyPracticeDuration(group.spanMs)}")
                if (!group.completed && reverse == 0 && !playing && group.playbackIds.all { rows.getValue(it).finished }) {
                    TextButton({ model.preview(PracticeGroupingChange.FinishAfter(group.playbackIds.last())) },
                        enabled = enabled) { Text("Zakończ sesję") }
                }
                if (expanded) {
                    group.playbackIds.forEachIndexed { i, id ->
                        val row = rows.getValue(id)
                        val status = when {
                            row.interrupted -> " · przerwane"
                            !row.finished -> " · w toku"
                            else -> ""
                        }
                        Text("${journalDate(row.startedAt, row.zoneId)} · ${dailyPracticeDuration(row.durationMs)}$status")
                        if (i > 0) TextButton({ model.preview(PracticeGroupingChange.SplitBefore(id)) },
                            enabled = enabled) { Text("Rozdziel przed odtworzeniem") }
                    }
                    if (index > 0) TextButton({
                        model.preview(PracticeGroupingChange.Join(groups[index - 1].playbackIds.last(), first.id))
                    }, enabled = enabled) { Text("Połącz z poprzednią") }
                    TextButton({ model.preview(PracticeGroupingChange.ResetGroup(first.id)) },
                        enabled = enabled) { Text("Resetuj") }
                }
            }
        }
    }
}
