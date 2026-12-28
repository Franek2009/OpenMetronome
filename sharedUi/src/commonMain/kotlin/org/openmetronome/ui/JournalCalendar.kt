package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import org.openmetronome.data.JournalMonth

@Composable
fun JournalCalendar(today: Long, activeDays: Set<Long>, selectedDay: Long?, selectDay: (Long?) -> Unit,
    status: Int, selectStatus: (Int) -> Unit) {
    var anchor by rememberSaveable { mutableLongStateOf(selectedDay ?: today) }
    val month = remember(anchor) { JournalMonth(anchor) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton({ anchor = month.first - 1 }, Modifier.semantics { contentDescription = "Poprzedni miesiąc" }) { Text("←") }
        Text(month.label, Modifier.testTag("calendar-month"), style = MaterialTheme.typography.titleLarge)
        TextButton({ anchor = month.next }, Modifier.semantics { contentDescription = "Następny miesiąc" }) { Text("→") }
    }
    Text("• aktywny dzień", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth()) {
        listOf("Pn", "Wt", "Śr", "Cz", "Pt", "So", "Nd").forEach { Text(it, Modifier.weight(1f)) }
    }
    repeat(month.weeks) { week ->
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { column ->
                val number = week * 7 + column - month.leading + 1
                if (number !in 1..month.length) Spacer(Modifier.weight(1f))
                else {
                    val day = month.first + number - 1
                    val active = day in activeDays
                    val chosen = selectedDay == day
                    TextButton({ selectDay(if (chosen) null else day) },
                        Modifier.weight(1f).sizeIn(minHeight = 48.dp).semantics {
                            contentDescription = "Historia ${JournalMonth.date(day)}"
                            selected = chosen
                            if (active) stateDescription = "Aktywny dzień"
                        }, contentPadding = PaddingValues(0.dp)) {
                        Text("$number${if (active) "•" else ""}", color = if (chosen) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface, textDecoration = if (chosen)
                            androidx.compose.ui.text.style.TextDecoration.Underline else null)
                    }
                }
            }
        }
    }
    selectedDay?.let { TextButton({ selectDay(null) }) { Text("${JournalMonth.date(it)} · pokaż wszystkie daty") } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Wszystkie sesje", "Zakończone", "Przerwane").forEachIndexed { index, label ->
            FilterChip(status == index, { selectStatus(index) }, label = { Text(label) })
        }
    }
}
