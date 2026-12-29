package org.openmetronome.ui

import androidx.compose.runtime.*
import kotlin.time.Clock
import kotlinx.coroutines.*
import org.openmetronome.data.*
import org.openmetronome.widget.*

/** Implemented by the containing app only. No path, URL, sample or journal record is sent to WidgetKit. */
interface AppleWidgetSink {
    fun publish(channel: String, values: Map<String, String>)
}

internal class AppleWidgets {
    var sink by mutableStateOf<AppleWidgetSink?>(null)
    var statistics by mutableStateOf(false)
    var command by mutableStateOf<String?>(null)
    val activity = mutableStateOf<WidgetShortcut?>(null)
}

@Composable
internal fun WidgetUpdates(widgets: AppleWidgets, journal: AppleJournal, active: Boolean, playback: WidgetPlayback) {
    val sink = widgets.sink ?: return
    LaunchedEffect(sink, playback) {
        sink.publish("playback", playback.fields())
    }
    if (!widgets.statistics || journal.restoring) return
    LaunchedEffect(journal, active) {
        if (!active) return@LaunchedEffect
        if (journal.sessions == null) journal.history.load()
        if (journal.preferences == null) journal.settings()
        if (journal.rows == null) journal.load()
        if (journal.fit.rows == null && journal.fit.screen == FitImportScreen.Closed) journal.fit.load()
    }
    val sessions = journal.sessions
    val manual = journal.rows
    val fit = journal.fit.rows
    val settings = journal.preferences
    val failed = journal.sessionReadFailed || journal.sessionWriteFailed
    LaunchedEffect(sink, sessions, manual, fit, settings, failed, active, playback.running) {
        // Checkpoints arrive while playing. Recalculate once the session has stopped.
        if (playback.running) return@LaunchedEffect
        if (sessions == null || settings == null || failed) {
            sink.publish("practice", emptyMap())
            sink.publish("music", emptyMap())
            return@LaunchedEffect
        }
        do {
            val now = Clock.System.now().toEpochMilliseconds()
            val practice = snapshot(now, null) { zone, today ->
                val month = today + 1 - journalTime(now, zone).date.takeLast(2).toInt()
                val zones = mutableMapOf<String, AppleJournalZone>()
                practiceWidget(sessions, today, month, settings.practice) { name, at ->
                    zones.getOrPut(name) { AppleJournalZone(name) }.sliceAt(at)
                }
            }
            val music = if (manual == null || fit == null) emptyMap() else snapshot(now, settings.musicZone) { zone, _ ->
                WidgetStatisticsProjector.music(journalTotals(manual + fit, sessions, now, zone, settings,
                    AppleJournalZone(zone)::sliceAt))
            }
            sink.publish("practice", practice)
            sink.publish("music", music)
            val until = listOfNotNull(practice["until"]?.toLongOrNull(), music["until"]?.toLongOrNull())
                .minOrNull() ?: return@LaunchedEffect
            if (active) delay((until - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1_000L))
        } while (active)
    }
}

private suspend fun snapshot(now: Long, requestedZone: String?,
    calculate: (String, Long) -> WidgetStatistics): Map<String, String> = withContext(Dispatchers.Default) {
    try {
        val zone = requestedZone ?: journalZoneId()
        val slice = AppleJournalZone(zone).sliceAt(now)
        calculate(zone, slice.epochDay).fields(slice.untilMs)
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { emptyMap() }
}
