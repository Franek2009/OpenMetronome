package org.openmetronome.ui.theme

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import org.openmetronome.data.AppData

private val seeds = listOf("Czerwony", "Pomarańczowy", "Żółty", "Limonkowy", "Zielony", "Turkusowy",
    "Błękitny", "Niebieski", "Fioletowy", "Liliowy", "Różowy", "Złoty").zip(
    listOf("#F75F59","#FF994A","#FBD45A","#9BD35A","#38D477","#30D5BF",
        "#4DC6F9","#648AFF","#9773F7","#DE7DFA","#FF76A2","#BB986A").map(::rgb))

@Composable
private fun Swatches(colors: List<Int>) {
    Row(Modifier.width(72.dp).height(24.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
        colors.forEach { Box(Modifier.weight(1f).fillMaxHeight().background(Color(it))) }
    }
}

@Composable
internal fun ThemePicker(data: AppData, close: () -> Unit) {
    val saved by data.appearance.collectAsStateWithLifecycle()
    var snapshot by rememberSaveable { mutableStateOf(ThemeCodec.encode(saved)) }
    val draft = remember(snapshot) { ThemeCodec.decode(snapshot) }
    val dark = isSystemInDarkTheme()
    var night by rememberSaveable { mutableStateOf(dark) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var colors by rememberSaveable { mutableStateOf(intArrayOf()) }
    var selected by rememberSaveable { mutableStateOf(intArrayOf()) }
    var style by rememberSaveable { mutableIntStateOf(0) }
    var variant by rememberSaveable { mutableIntStateOf(0) }
    var options by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var outgoing by rememberSaveable { mutableStateOf<String?>(null) }
    val preview = if (editing == null) draft.current(night) else Palette(editing!!, "Podgląd", colors.toList())
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val resolver = context.contentResolver
    fun edit(item: Palette?, copy: Boolean) {
        editing = if (item == null || copy) ThemeCodec.newId() else item.id
        val base = item?.name ?: "Mój motyw"
        name = base
        var n = 1
        while ((builtins + draft.custom).any { it.id != editing && it.name.equals(name, true) }) {
            name = base.take(34) + " " + ++n
        }
        style = if (item == null) 0 else -1
        selected = if (item == null) intArrayOf(seeds[4].second) else intArrayOf()
        variant = 0
        colors = (item?.colors ?: suggest(selected.toList(), 0, 0)).toIntArray()
        options = null
        error = null
    }
    fun cancel() {
        error = null
        if (editing != null) editing = null else close()
    }
    BackHandler { cancel() }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    val bytes = ByteArray(16385)
                    var size = 0
                    checkNotNull(resolver.openInputStream(uri)).use { input ->
                        while (size < bytes.size) {
                            val count = input.read(bytes, size, bytes.size - size)
                            if (count < 0) break
                            require(count > 0)
                            size += count
                        }
                    }
                    require(size < bytes.size)
                    ThemeCodec.import(bytes.decodeToString(0, size, throwOnInvalidSequence = true))
                }
                edit(imported, true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Wybierz motyw JSON w wersji 1 z czterema kolorami, do 16 KB." }
        }
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = outgoing
        outgoing = null
        if (uri != null && text != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) } }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Nie udało się zapisać pliku motywu." }
        }
    }
    PaletteTheme(preview) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                key(tab, editing) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (editing == null) "Motywy" else "Własny motyw", style = MaterialTheme.typography.headlineSmall)
                        Surface(shape = MaterialTheme.shapes.medium, color = Color(preview.panel), contentColor = Color(foreground(preview.panel))) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text(if (editing != null) name else preview.name, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("120", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                                    Text("  BPM   4/4")
                                    Spacer(Modifier.weight(1f))
                                    Swatches(preview.colors)
                                }
                                Row(Modifier.height(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    repeat(4) { i ->
                                        val active = i == 1
                                        val color = readable(preview.colors[if (active) 3 else 2], preview.panel, 3.05)
                                        Box(Modifier.weight(1f).height(if (active) 8.dp else 3.dp).background(Color(color)))
                                    }
                                }
                            }
                        }
                        if (editing != null) {
                            ColorMixer(selected.toList(), style, variant, colors.toList(),
                                change = { picks, mode, cycle ->
                                    selected = picks.toIntArray()
                                    style = mode
                                    variant = cycle
                                    colors = suggest(picks, mode, cycle).toIntArray()
                                }, manual = { i, value ->
                                    colors = colors.clone().also { it[i] = value }
                                    style = -1
                                })
                            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Nazwa motywu") }, singleLine = true)
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                listOf("Palety", "Moje", "Tryb").forEachIndexed { index, label ->
                                    FilterChip(tab == index, { tab = index }, label = { Text(label) })
                                }
                            }
                            if (tab == 2) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Zgodnie z systemem", Modifier.weight(1f))
                                    Switch(draft.automatic, { night = dark; snapshot = ThemeCodec.encode(draft.copy(automatic = it)) })
                                }
                                if (draft.automatic) listOf(false, true).forEach { mode ->
                                    OutlinedButton({ night = mode; tab = 0 }, Modifier.fillMaxWidth()) {
                                        Text((if (mode) "Noc · " else "Dzień · ") + draft.current(mode).name)
                                    }
                                }
                                TextButton({
                                    snapshot = ThemeCodec.encode(Appearance(custom = draft.custom))
                                    tab = 0
                                }) { Text("Przywróć Open Green") }
                            } else {
                                if (draft.automatic) Text(if (night) "Paleta nocna" else "Paleta dzienna")
                                OutlinedButton({ edit(null, true) }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Text("+ Stwórz motyw") }
                                if (tab == 1) TextButton({
                                    try { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                                    catch (_: android.content.ActivityNotFoundException) { error = "Brak systemowego wyboru pliku." }
                                }) { Text("Importuj JSON") }
                                (if (tab == 0) builtins else draft.custom).forEach { item ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Row(Modifier.weight(1f).heightIn(min = 48.dp)
                                            .clickable { snapshot = ThemeCodec.encode(draft.choose(item.id, night)) }
                                            .semantics { this.selected = item.id == preview.id },
                                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Swatches(item.colors)
                                            Text(item.name, Modifier.weight(1f))
                                            if (item.id == preview.id) Text("✓")
                                        }
                                        IconButton({ options = item.id }, Modifier.semantics { contentDescription = "Opcje motywu ${item.name}" }) { Text("•••") }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(::cancel) { Text("Anuluj") }
                    Button({
                        var value = draft
                        if (editing != null) {
                            val title = name.trim()
                            if (title.isEmpty() || (builtins + draft.custom).any { it.id != editing && it.name.equals(title, true) }) {
                                error = "Wpisz inną, niepowtarzalną nazwę."
                                return@Button
                            }
                            val item = runCatching { preview.copy(name = title) }.getOrNull()
                            if (item == null) { error = "Sprawdź nazwę motywu."; return@Button }
                            value = draft.copy(custom = listOf(item) + draft.custom.filterNot { it.id == editing }).choose(item.id, night)
                        }
                        if (saving) return@Button
                        saving = true
                        val pending = data.saveAppearance(value)
                        scope.launch {
                            try { if (pending.await()) close() }
                            finally { saving = false }
                        }
                    }, enabled = !saving, shape = MaterialTheme.shapes.medium) { Text(if (editing == null) "Zastosuj" else "Zapisz i użyj") }
                }
            }
        }
        options?.let { id ->
            val item = draft.find(id)
            fun dismiss() { options = null; removing = false }
            AlertDialog(onDismissRequest = ::dismiss, title = { Text(if (removing) "Usunąć motyw ${item.name}?" else item.name) },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (removing) Text("Potwierdź zmianę przyciskiem Zastosuj na liście motywów.")
                    else {
                        TextButton({ edit(item, true) }) { Text("Utwórz kopię") }
                        TextButton({
                            outgoing = ThemeCodec.export(item)
                            dismiss()
                            try { exportFile.launch("OpenMetronome-${item.id}.json") }
                            catch (_: android.content.ActivityNotFoundException) { error = "Brak systemowego wyboru pliku." }
                        }) { Text("Eksportuj JSON") }
                        TextButton({
                            dismiss()
                            scope.launch {
                                try {
                                    val uri = withContext(Dispatchers.IO) {
                                        val folder = java.io.File(context.cacheDir, "shared-themes").apply { mkdirs() }
                                        val file = java.io.File.createTempFile("OpenMetronome-", ".json", folder)
                                        file.writeText(ThemeCodec.export(item))
                                        androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.themes", file)
                                    }
                                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "application/json"
                                        putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(android.content.Intent.createChooser(send, "Udostępnij motyw"))
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { error = "Nie udało się udostępnić motywu. Spróbuj wyeksportować JSON." }
                            }
                        }) { Text("Udostępnij plik") }
                        if (item in draft.custom) {
                            TextButton({ edit(item, false) }) { Text("Edytuj") }
                            TextButton({ removing = true }) { Text("Usuń") }
                        }
                    }
                } }, confirmButton = { if (removing) TextButton({ snapshot = ThemeCodec.encode(draft.remove(id)); dismiss() }) { Text("Usuń") } },
                dismissButton = { TextButton(::dismiss) { Text("Anuluj") } })
        }
    }
}

@Composable
private fun ColorMixer(picks: List<Int>, style: Int, variant: Int, colors: List<Int>,
    change: (List<Int>, Int, Int) -> Unit, manual: (Int, Int) -> Unit) {
    val inputs = picks.ifEmpty { colors.takeLast(2).distinct() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Wybierz 1–3 kolory", Modifier.weight(1f))
        TextButton({ change(inputs, style.coerceAtLeast(0), (variant + 1) % 15) }) { Text("Pomieszaj") }
    }
    FlowRow(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth(), maxItemsInEachRow = 6) {
        seeds.forEach { (title, c) ->
            val picked = c in picks
            IconToggleButton(picked, { enabled ->
                val updated = if (enabled) picks + c else picks - c
                if (updated.size in 1..3) change(updated, style.coerceAtLeast(0), variant)
            }, Modifier.semantics { contentDescription = title }, enabled = picked || picks.size < 3) {
                Box(Modifier.size(30.dp).background(Color(c), CircleShape), contentAlignment = Alignment.Center) {
                    if (picked) Text("✓", color = Color(foreground(c)), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
        listOf("Spokojny", "Wyrazisty", "Jasny").forEachIndexed { i, label ->
            Column(Modifier.clickable { change(inputs, i, variant) }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Swatches(suggest(inputs, i, variant))
                Text((if (style == i) "✓ " else "") + label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    var details by rememberSaveable { mutableStateOf(false) }
    TextButton({ details = !details }) { Text(if (details) "Ukryj suwaki" else "Dobierz kolory ręcznie") }
    if (details) {
        var index by rememberSaveable { mutableIntStateOf(0) }
        FlowRow {
            listOf("Tło", "Panel", "Akcent", "Puls").forEachIndexed { i, label ->
                FilterChip(index == i, { index = i }, label = { Text(label) })
            }
        }
        listOf("Czerwony", "Zielony", "Niebieski").forEachIndexed { i, label ->
            val shift = 16 - i * 8
            val v = colors[index] ushr shift and 255
            Text("$label · $v")
            Slider(v.toFloat(), { manual(index, (colors[index] and (255 shl shift).inv()) or (it.toInt() shl shift)) },
                valueRange = 0f..255f, modifier = Modifier.semantics { contentDescription = label })
        }
    }
}
