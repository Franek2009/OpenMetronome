package org.openmetronome.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AppNavigation(
    page: String,
    items: List<Pair<String, String>> = listOf("Metronom" to "Metronom", "Presety" to "Presety", "Statystyki" to "Dziennik", "Ustawienia" to "Więcej"),
    select: (String) -> Unit,
) {
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { index, (target, title) ->
            val active = page == target || (page == "Motywy" && target == "Ustawienia")
            val ink = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.weight(if (largeText && index == 0) 1.22f else 1f).testTag("navigation-$target")
                .clickable(role = Role.Tab) { select(target) }.semantics {
                    selected = active
                    if (target == "Presety") contentDescription = title
                }.padding(vertical = 5.dp).heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                if (!largeText) Canvas(Modifier.size(22.dp)) {
                    val u = size.width / 24
                    fun line(a: Int, b: Int, c: Int, d: Int) =
                        drawLine(ink, Offset(a*u, b*u), Offset(c*u, d*u), 1.8f*u)
                    when (target) {
                        "Metronom" -> { line(4,21,9,3); line(9,3,14,3); line(15,7,19,21); line(4,21,19,21); line(5,17,18,17); line(11,14,18,3) }
                        "Presety" -> { line(2,7,21,7); line(2,17,21,17)
                            drawCircle(ink, 3*u, Offset(16*u,7*u)); drawCircle(ink, 3*u, Offset(8*u,17*u)) }
                        "Statystyki" -> { drawRect(ink, Offset(5*u,3*u), androidx.compose.ui.geometry.Size(15*u,18*u), style = Stroke(1.7f*u))
                            for (y in listOf(8,12,16)) { line(3,y,6,y); line(9,y,16,y) } }
                        else -> for (x in listOf(4,12,20)) drawCircle(ink, 2*u, Offset(x*u,12*u))
                    }
                }
                Text(title, style = MaterialTheme.typography.labelMedium, color = ink,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                Spacer(Modifier.padding(top = 3.dp).size(32.dp, 3.dp).background(if (active) ink else Color.Transparent))
            }
        }
    }
}
