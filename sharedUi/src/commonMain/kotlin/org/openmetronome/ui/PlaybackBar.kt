package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import org.openmetronome.ui.theme.LocalPalette
import org.openmetronome.ui.theme.foreground
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openmetronome.audio.*

@Composable
fun PlaybackBar(
    state: MetronomeState, onStart: () -> Unit, onStop: () -> Unit,
    buttonLabel: String, message: String?, startEnabled: Boolean, savingSession: Boolean = false,
    tap: (() -> Unit)? = null, tapLabel: String = "Tap tempo", compact: Boolean = false,
) {
    val waitingForSave = savingSession && !state.keepsScreenOn
    Surface {
        BoxWithConstraints {
            val expanded = maxWidth >= 600.dp && maxHeight >= 600.dp
            Column(Modifier.fillMaxWidth().then(if (compact) Modifier else Modifier.navigationBarsPadding()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.widthIn(max = 900.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val panel = LocalPalette.current.panel
                    if (tap != null) Button(tap, Modifier.weight(1f).heightIn(min = 56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(panel), contentColor = Color(foreground(panel))),
                        contentPadding = PaddingValues(4.dp), shape = MaterialTheme.shapes.medium) {
                        Text(tapLabel, style = MaterialTheme.typography.titleMedium)
                    }
                    Button(shape = MaterialTheme.shapes.medium, onClick = if (state.keepsScreenOn) onStop else onStart,
                        enabled = !waitingForSave && state.audio.status != PlaybackStatus.STOPPING && (state.keepsScreenOn || startEnabled),
                        modifier = Modifier.weight(1f).testTag(if (state.keepsScreenOn) "stop" else "start")
                            .sizeIn(minHeight = if (expanded) 64.dp else 56.dp)) {
                        if (!waitingForSave && state.audio.status in listOf(PlaybackStatus.PLAYING, PlaybackStatus.STOPPED)) {
                            val ink = LocalContentColor.current
                            androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
                                if (state.keepsScreenOn) drawRect(ink)
                                else drawPath(androidx.compose.ui.graphics.Path().apply {
                                    moveTo(0f, 0f); lineTo(size.width, center.y); lineTo(0f, size.height); close()
                                }, ink)
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(buttonLabel, style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (message != null) Text(message, modifier = Modifier.widthIn(max = 560.dp), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
