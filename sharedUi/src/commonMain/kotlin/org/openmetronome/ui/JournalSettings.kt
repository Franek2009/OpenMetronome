package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.openmetronome.data.*

@Composable
fun StatisticsThresholdDialog(value: StatisticsPreferences, close: () -> Unit, apply: (StatisticsPreferences) -> Unit) {
    var session by rememberSaveable { mutableStateOf(value.minimumSessionSeconds.toString()) }
    var day by rememberSaveable { mutableStateOf(value.activeDayMinutes.toString()) }
    val seconds = session.toIntOrNull()?.takeIf { it in 0..3600 }
    val minutes = day.toIntOrNull()?.takeIf { it in 0..1440 }
    AlertDialog(onDismissRequest = close, title = { Text("Progi aktywności") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Zmiana progów przeliczy historię. Sesje nie zostaną usunięte.")
            OutlinedTextField(session, { if (it.length <= 4 && it.all(Char::isDigit)) session = it },
                label = { Text("Minimum sesji, sekundy (0–3600)") }, isError = seconds == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(day, { if (it.length <= 4 && it.all(Char::isDigit)) day = it },
                label = { Text("Aktywny dzień, minuty (0–1440)") }, isError = minutes == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
    }, confirmButton = { TextButton({ if (seconds != null && minutes != null) { apply(StatisticsPreferences(seconds, minutes)); close() } },
        enabled = seconds != null && minutes != null) { Text("Zastosuj progi") } },
        dismissButton = { TextButton(close) { Text("Anuluj") } })
}

@Composable
fun JournalMusicSettings(value: JournalPreferences, close: () -> Unit, save: (JournalPreferences) -> Unit) {
    var zone by rememberSaveable { mutableStateOf(value.musicZone ?: journalZoneId()) }
    var day by rememberSaveable { mutableStateOf(value.musicDayMinutes.toString()) }
    var goal by rememberSaveable { mutableStateOf((value.weeklyGoalDays ?: 5).toString()) }
    var enabled by rememberSaveable { mutableStateOf(value.weeklyGoalDays != null) }
    val result = runCatching { value.copy(musicZone = zone, musicDayMinutes = day.toInt(), weeklyGoalDays = if (enabled) goal.toInt() else null) }.getOrNull()
    AlertDialog(onDismissRequest = close, title = { Text("Statystyki muzyczne") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(day, { day = it }, label = { Text("Aktywny dzień, minuty") })
            OutlinedTextField(zone, { zone = it }, label = { Text("Strefa czasowa, np. Europe/Warsaw") })
            Row { Text("Cel tygodniowy"); Switch(enabled, { enabled = it }) }
            if (enabled) OutlinedTextField(goal, { goal = it }, label = { Text("Aktywne dni (1–7)") })
            if (result == null) Text("Sprawdź ustawienia.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton({ result?.let(save) }, enabled = result != null) { Text("Zapisz") } },
        dismissButton = { TextButton(close) { Text("Anuluj") } })
}
