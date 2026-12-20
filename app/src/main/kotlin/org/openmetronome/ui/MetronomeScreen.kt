package org.openmetronome.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.tooling.preview.Preview
import kotlin.math.roundToInt
import org.openmetronome.R
import org.openmetronome.audio.MetronomeState
import org.openmetronome.domain.model.*

@Composable
fun MetronomeScreen(
    state: MetronomeState,
    onTempoChange: (Int) -> Unit,
    onIncreaseTempo: () -> Unit,
    onDecreaseTempo: () -> Unit,
    onTimeSignatureChange: (TimeSignature) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onConfigChange: (MetronomeConfig) -> Unit = {},
    onTapTempo: () -> Unit = {},
    onResetTapTempo: () -> Unit = {},
    showPlaybackControls: Boolean = true,
    onAdjustTempo: (Int) -> Unit = { onTempoChange((state.config.tempo.bpm + it).coerceIn(20, 300)) },
    onBeatAccent: (Int) -> Unit = { onConfigChange(state.config.cycleBeatAccent(it)) },
    onFullscreen: (() -> Unit)? = null,
    onFinishSession: (() -> Unit)? = null,
    customSamples: List<org.openmetronome.data.CustomSampleItem> = emptyList(),
) {
    val config = state.config
    // Form-factor classification only, not pixel sizing. Content height changes with IME.
    @SuppressLint("ConfigurationScreenWidthHeight")
    val windowHeightDp = LocalConfiguration.current.screenHeightDp.toFloat()
    var tempoEditorOpen by rememberSaveable { mutableStateOf(false) }
    var soundsOpen by rememberSaveable { mutableStateOf(false) }
    var percentOpen by rememberSaveable { mutableStateOf(false) }
    var divisionOpen by rememberSaveable { mutableStateOf(false) }
    var metersOpen by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { onResetTapTempo() } }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = { if (showPlaybackControls) PlaybackControls(state, onStart, onStop, tap = onTapTempo) }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            // IME changes the available content height, not the window's form factor.
            val layout = InstrumentLayout.choose(maxWidth.value, windowHeightDp)
            val tablet = layout.tablet
            val short = layout == InstrumentLayout.PHONE_WIDE
            val compactInstrument = short || (!tablet && maxHeight < 480.dp)
            val phoneSpacing = ((maxHeight.value - (if (state.keepsScreenOn) 490f else 452f)) / 8f).coerceIn(0f, 32f).dp
            val instrument: @Composable ColumnScope.() -> Unit = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
                    if (largeText || (short && this@BoxWithConstraints.maxWidth < 750.dp)) {
                        Text("♩", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    } else {
                        Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    IconButton({ soundsOpen = true }, Modifier.semantics { contentDescription = "Brzmienie" }) {
                        val ink = LocalContentColor.current
                        Canvas(Modifier.size(24.dp)) {
                            val u = size.width / 24
                            drawPath(androidx.compose.ui.graphics.Path().apply {
                                moveTo(3*u,9*u); lineTo(7*u,9*u); lineTo(13*u,4*u); lineTo(13*u,20*u)
                                lineTo(7*u,15*u); lineTo(3*u,15*u); close()
                            }, ink, style = Stroke(1.7f*u))
                            listOf(7f,10f).forEach { r -> drawArc(ink, -44f, 88f, false,
                                Offset((11-r)*u,(12-r)*u), androidx.compose.ui.geometry.Size(2*r*u,2*r*u), style = Stroke(1.7f*u)) }
                        }
                    }
                    onFullscreen?.let { TextButton(it, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Pełny ekran") } }
                }
                PulseLamps(state, onBeatAccent, tablet)
                TempoPanel(config, onTempoChange, onIncreaseTempo, onDecreaseTempo, onAdjustTempo,
                    large = tablet, short = compactInstrument, onEditTempo = { tempoEditorOpen = true },
                    displayed = state.audio.activeConfig.takeIf { state.keepsScreenOn } ?: config)
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                    val meter = config.timeSignature
                    val division = when (config.rhythm.subdivision) {
                        Subdivision.TRIPLETS -> "Triole"
                        Subdivision.DOTTED -> "3:1"
                        else -> config.rhythm.subdivision.offsets.size.toString()
                    }
                    listOf("Metrum" to "${meter.numerator}/${meter.denominator}",
                        "Podział" to division, "Tempo" to "${config.tempoPercent.percent}%").forEachIndexed { index, pair ->
                        if (index != 0) VerticalDivider(Modifier.padding(vertical = 8.dp))
                        Column(Modifier.weight(1f).clickable(role = Role.Button) {
                            when (index) {
                                0 -> metersOpen = true
                                1 -> divisionOpen = true
                                else -> percentOpen = true
                            }
                        }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(pair.first, style = MaterialTheme.typography.labelLarge)
                            Text(pair.second, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                HorizontalDivider()
                onFinishSession?.let { TextButton(it) { Text("Zakończ sesję") } }
            }
            val rhythm: @Composable ColumnScope.() -> Unit = {
                config.timeSignature.accentGroupings.takeIf { it.isNotEmpty() }?.let { groups ->
                    Text("Grupowanie akcentów", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        groups.forEach { pattern ->
                            val grouped = config.withAccentGroups(pattern)
                            FilterChip(config.beatAccents == grouped.beatAccents,
                                { onConfigChange(grouped) }, label = { Text(pattern.joinToString("+")) })
                        }
                    }
                }
                if (tablet) RhythmControls(config, onConfigChange, large = true)
            }
            val training: @Composable ColumnScope.() -> Unit = {
                TrainingPanel(config, onConfigChange, initiallyExpanded = tablet)
                state.audio.activeConfig?.takeIf { state.keepsScreenOn }?.let { active ->
                    Text("Aktualnie: ${active.effectiveBpmLabel} BPM · wyciszenia ${active.silence.probability}%",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            when (layout) {
                InstrumentLayout.TABLET_PORTRAIT -> {
                    Column(Modifier.fillMaxSize().testTag("layout-tablet-portrait").verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        InstrumentSurface(Modifier.testTag("instrument-panel"), prominent = true, content = instrument)
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            InstrumentSurface(Modifier.weight(1f).testTag("rhythm-panel"), content = rhythm)
                            InstrumentSurface(Modifier.weight(1f).testTag("training-panel"), content = training)
                        }
                    }
                }
                InstrumentLayout.TABLET_LANDSCAPE -> {
                    Row(Modifier.fillMaxSize().testTag("layout-tablet-landscape").padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center) {
                            InstrumentSurface(Modifier.testTag("instrument-panel"), prominent = true, content = instrument)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            InstrumentSurface(Modifier.testTag("rhythm-panel"), content = rhythm)
                            InstrumentSurface(Modifier.testTag("training-panel"), content = training)
                        }
                    }
                }
                InstrumentLayout.PHONE_WIDE -> {
                    Row(Modifier.fillMaxSize().testTag("layout-phone-wide").padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1.1f).fillMaxHeight().testTag("instrument-panel").verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(0.dp), content = instrument)
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            training(); rhythm()
                        }
                    }
                }
                InstrumentLayout.PHONE -> {
                    Column(Modifier.fillMaxSize().testTag("layout-phone").verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.fillMaxWidth().testTag("instrument-panel"), verticalArrangement = Arrangement.spacedBy(phoneSpacing), content = instrument)
                        training(); rhythm()
                    }
                }
            }
        }
    }
    if (tempoEditorOpen) TempoEditorDialog(config.tempo.bpm,
        onConfirm = { onTempoChange(it); tempoEditorOpen = false }, onDismiss = { tempoEditorOpen = false })
    if (soundsOpen) AlertDialog(onDismissRequest = { soundsOpen = false }, title = { Text("Brzmienie i głośność") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { SoundControls(config, onConfigChange, customSamples = customSamples) } },
        confirmButton = { TextButton({ soundsOpen = false }) { Text("Gotowe") } })
    if (percentOpen) AlertDialog(onDismissRequest = { percentOpen = false }, title = { Text("Procent tempa") },
        text = { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TempoPercent.entries.forEach { factor ->
                FilterChip(config.tempoPercent == factor, { onConfigChange(config.copy(tempoPercent = factor)); percentOpen = false },
                    label = { Text("${factor.percent}%") })
            }
        } }, confirmButton = { TextButton({ percentOpen = false }) { Text("Anuluj") } })
    if (divisionOpen) AlertDialog(onDismissRequest = { divisionOpen = false }, title = { Text("Podział") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { RhythmControls(config, onConfigChange) } },
        confirmButton = { TextButton({ divisionOpen = false }) { Text("Gotowe") } })
    if (metersOpen) AlertDialog(onDismissRequest = { metersOpen = false }, title = { Text("Metrum") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            TimeSignature.entries.forEach { signature ->
                TextButton({ onTimeSignatureChange(signature); metersOpen = false }, Modifier.fillMaxWidth()) {
                    Text("${signature.numerator}/${signature.denominator}")
                }
            }
        } }, confirmButton = { TextButton({ metersOpen = false }) { Text("Anuluj") } })
}

@Composable
private fun PulseLamps(state: MetronomeState, onCycle: (Int) -> Unit, large: Boolean) {
    val requested = state.config
    val pulse = state.audio.pulse.takeIf { requested.visualPulse && state.keepsScreenOn }
    val activeMeter = state.audio.activeConfig?.timeSignature ?: requested.timeSignature
    val p = org.openmetronome.ui.theme.LocalPalette.current
    val pulseInk = remember(p) { Color(p.pulse) }
    val hitText = remember(p) { Color(org.openmetronome.ui.theme.foreground(p.pulse)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(requested.timeSignature.pulsesPerBar) { beat ->
            val accent = requested.beatAccentAt(beat)
            val active = pulse?.beat == beat && beat < activeMeter.pulsesPerBar
            val label = when (accent) { ClickAccent.NORMAL -> "zwykły"; ClickAccent.ACCENT -> "akcent"; ClickAccent.MUTE -> "cisza" }
            val ink = if (active) hitText else MaterialTheme.colorScheme.onSurface
            Column(Modifier.weight(1f).heightIn(min = if (large) 64.dp else 48.dp)
                .background(if (active) pulseInk else Color.Transparent, MaterialTheme.shapes.medium)
                .clickable(role = Role.Button) { onCycle(beat) }
                .semantics(mergeDescendants = true) {
                    contentDescription = "Puls ${beat + 1}: $label"
                    stateDescription = if (active) "Teraz${if (pulse.silent) ", wyciszony" else ""}" else label
                }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("${beat + 1}", style = MaterialTheme.typography.titleLarge, color = ink,
                    textDecoration = if (accent == ClickAccent.MUTE) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                Box(Modifier.fillMaxWidth().height(9.dp), contentAlignment = Alignment.Center) {
                    val strong = accent == ClickAccent.ACCENT
                    Spacer(Modifier.fillMaxWidth(if (accent == ClickAccent.MUTE) .3f else .94f)
                        .height(if (strong) 7.dp else 3.dp).background(if (active) ink else
                            if (strong) Color(p.accent) else MaterialTheme.colorScheme.outline))
                }
            }
        }
    }
    if (pulse != null) Text(if (pulse.bar < 0) "Odliczanie: ${-pulse.bar} takt · puls ${pulse.beat + 1}"
        else "Takt ${pulse.bar + 1} · puls ${pulse.beat + 1}${if (pulse.silent) " · cisza" else ""}",
        style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun TempoPanel(config: MetronomeConfig, onTempo: (Int) -> Unit, onIncrease: () -> Unit,
    onDecrease: () -> Unit, onAdjust: (Int) -> Unit, large: Boolean, short: Boolean,
    onEditTempo: () -> Unit, displayed: MetronomeConfig = config) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val expandedControls = large && maxWidth >= 480.dp
    val numericSize = minOf(if (expandedControls) 138f else if (large) 112f else if (short) 90f else 108f,
        (maxWidth.value - (if (expandedControls) 160 else 104) - 24).coerceAtLeast(60f) /
            (displayed.effectiveBpmLabel.length * .62f * androidx.compose.ui.platform.LocalDensity.current.fontScale)).coerceAtLeast(20f).sp
    val palette = org.openmetronome.ui.theme.LocalPalette.current
    val lcd = palette.id == "retro-lcd"
    val dial = if (lcd) Modifier.background(Color(palette.panel)) else Modifier
    CompositionLocalProvider(LocalContentColor provides if (lcd) Color(palette.colors[3]) else LocalContentColor.current) {
    Row(Modifier.fillMaxWidth().then(dial), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            TempoStep("−1", stringResource(R.string.decrease_tempo), config.tempo.bpm > 20, expandedControls, onDecrease)
            TempoStep("−5", "Zmniejsz tempo o 5 BPM", config.tempo.bpm > 20, expandedControls) { onAdjust(-5) }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val description = if (displayed.tempoPercent == org.openmetronome.domain.model.TempoPercent.FULL)
                stringResource(R.string.tempo_value, displayed.tempo.bpm) else "Tempo wynikowe ${displayed.effectiveBpmLabel} BPM"
            Text(displayed.effectiveBpmLabel, fontSize = numericSize, lineHeight = numericSize, maxLines = 1, softWrap = false, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 80.dp)
                    .clickable(role = Role.Button, onClick = onEditTempo)
                    .semantics { contentDescription = description })
            Text(stringResource(if (config.timeSignature.pulseUnit == PulseUnit.EIGHTH) R.string.tempo_eighth else R.string.tempo_quarter),
                style = MaterialTheme.typography.labelMedium)
        }
        Column {
            TempoStep("+1", stringResource(R.string.increase_tempo), config.tempo.bpm < 300, expandedControls, onIncrease)
            TempoStep("+5", "Zwiększ tempo o 5 BPM", config.tempo.bpm < 300, expandedControls) { onAdjust(5) }
        }
    }
    }
    }
    if (config.tempoPercent != TempoPercent.FULL || displayed.tempo != config.tempo)
        Text("Baza ${config.tempo.bpm} BPM × ${config.tempoPercent.percent}% = ${config.effectiveBpmLabel} BPM",
            style = MaterialTheme.typography.bodySmall)
    val sliderLabel = stringResource(R.string.tempo_slider)
    val ink = MaterialTheme.colorScheme.outline
    val needle = MaterialTheme.colorScheme.primary
    val step = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
    var remainder by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { delta ->
        remainder -= delta
        val count = (remainder / step).toInt()
        if (count != 0) { remainder -= count * step; onAdjust(count) }
    }
    Canvas(Modifier.fillMaxWidth().height(48.dp)
        .draggable(drag, Orientation.Horizontal, onDragStarted = { remainder = 0f })
        .semantics {
            contentDescription = sliderLabel
            progressBarRangeInfo = ProgressBarRangeInfo(config.tempo.bpm.toFloat(), 20f..300f, 279)
            setProgress { value -> onTempo(value.roundToInt().coerceIn(20, 300)); true }
        }) {
        val side = (size.width / (2 * step)).toInt()
        for (i in -side..side) {
            val value = config.tempo.bpm + i
            if (value !in 20..300) continue
            val h = when { i == 0 -> 18; value % 10 == 0 -> 12; value % 5 == 0 -> 8; else -> 5 }.dp.toPx()
            val x = center.x + i * step
            drawLine(if (i == 0) needle else ink, Offset(x,center.y-h), Offset(x,center.y+h), if (i == 0) 3.dp.toPx() else 1.dp.toPx())
        }
    }
}

/** Hoisted above layout branches so IME, rotation and resizing cannot dispose the editor. */
@Composable
private fun TempoEditorDialog(initialBpm: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
        var draft by rememberSaveable { mutableStateOf(initialBpm.toString()) }
        val bpm = draft.toIntOrNull()?.takeIf { it in 20..300 }
        AlertDialog(onDismissRequest = onDismiss, title = { Text("Ustaw tempo") }, text = {
            OutlinedTextField(draft, { if (it.length <= 4 && it.all(Char::isDigit)) draft = it },
                label = { Text("Bazowe BPM (20–300)") }, isError = bpm == null, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }, confirmButton = { TextButton({ bpm?.let(onConfirm) }, enabled = bpm != null) { Text("Zastosuj") } },
            dismissButton = { TextButton(onDismiss) { Text("Anuluj") } })
}

@Composable
private fun TempoStep(label: String, description: String, enabled: Boolean, large: Boolean, action: () -> Unit) {
    TextButton(action, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current), contentPadding = PaddingValues(8.dp),
        modifier = Modifier.sizeIn(minWidth = if (large) 80.dp else 52.dp, minHeight = if (large) 64.dp else 48.dp)
            .semantics { contentDescription = description }) { Text(label, style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium) }
}

@Composable
private fun InstrumentSurface(modifier: Modifier = Modifier, prominent: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(if (prominent) 24.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Preview(name = "Telefon", widthDp = 360, heightDp = 800)
@Preview(name = "Tablet", widthDp = 800, heightDp = 600)
@Preview(name = "Duży tekst", widthDp = 360, heightDp = 800, fontScale = 1.6f)
@Composable
private fun InstrumentPreview() {
    org.openmetronome.ui.theme.OpenMetronomeTheme {
        MetronomeScreen(MetronomeState(), {}, {}, {}, {}, {}, {})
    }
}
