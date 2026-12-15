package s1a

import android.app.AlertDialog
import org.openmetronome.data.ConfigCodec
import org.openmetronome.sync.isolated.PresetProjection
import org.openmetronome.sync.isolated.PresetValue
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.widget.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal data class LibraryRow(val record: String, val state: PresetProjection, val variants: List<PresetValue>)

/** Private lab only. No deep links, saved invitations, automatic pairing or background discovery. */
class NetworkScreen : GateWindow() {
    private val local get() = currentScope?.subnet?.local?.hostAddress.orEmpty()
    private val remote get() = peer.text.toString().trim()
    companion object {
        // Serializes administrative intents even when an Activity has already paused.
        private val deciding = java.util.concurrent.atomic.AtomicBoolean()
        private val journalWriter = java.util.concurrent.Executors.newSingleThreadExecutor()
        private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    }
    @Volatile internal var currentScope: WifiScope? = null
    @Volatile internal var beforeAck: (() -> Unit)? = null
    @Volatile internal var controlPending: String? = null
    private val journal by lazy { PendingDecision(noBackupFilesDir) }
    private var displayedPin: String? = null
    private var sequence = 0
    private val devices by lazy { panel() }
    private val rows by lazy { panel() }
    private fun panel() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private val status by lazy { TextView(this) }
    private val library by lazy { TextView(this) }
    private val peer by lazy { EditText(this) }
    internal val code by lazy { EditText(this) }
    internal val qr by lazy { ImageView(this) }
    private val actions = mutableListOf<Button>()
    private var discovery: LocalDiscovery? = null
    private var incoming: ByteArray? = null
    internal var prompt: AlertDialog? = null
    private var running = false
    @Volatile private var foreground = false
    @Volatile private var cancelled = false
    @Volatile private var abort: ((String) -> Unit)? = null
    private var counts = ""

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 72, 36, 80)
        }
        setContentView(ScrollView(this).apply { addView(column) })
        fun action(label: String, block: () -> Unit) {
            val button = Button(this).apply { text = label; setOnClickListener { block() } }
            column.addView(button)
            actions.add(button)
        }
        column.addView(TextView(this).apply { text = "Synchronizacja DEV · tylko presety syntetyczne"; textSize = 21f })
        column.addView(status)
        column.addView(devices)
        column.addView(qr)
        column.addView(peer.apply { hint = "Adres IPv4 drugiego urządzenia"; isSaveEnabled = false })
        column.addView(code.apply {
            hint = "Kod sześciocyfrowy"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        })
        action("Znajdź w sieci") { discover() }
        action("Zaproś kodem") {
            code.setText(Runner.RNG.nextInt(1000000).toString().padStart(6, '0'))
            start("pairReplica", true)
        }
        action("Połącz kodem") { start("pairReplica") }
        action("Pokaż QR") { start("pairReplica", true, true) }
        action("Połącz przez QR") {
            if (incoming != null) start("pairReplica", false, true)
            else if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 45)
            else scan()
        }
        action("Przyjmij synchronizację") { start("transferReplica", true) }
        action("Synchronizuj") { start("transferReplica") }
        action("Dodaj preset testowy") { start("add") }
        action("Odśwież bibliotekę") { start("library") }
        fun control(label: String, command: () -> Unit) {
            column.addView(Button(this).apply { text = label; setOnClickListener { command() } })
        }
        control("Anuluj transfer") { signal("cancel") }
        control("Wyłącz synchronizację") { control("disable") }
        action("Włącz synchronizację") {
            if (Build.VERSION.SDK_INT == 36 && checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf("android.permission.NEARBY_WIFI_DEVICES"), 46)
            else start("enable")
        }
        control("Cofnij zaufanie") {
            val target = displayedPin
            if (target == null) {
                status.text = "Wybierz urządzenie"
                return@control
            }
            prompt = AlertDialog.Builder(this).setTitle("Odłączyć ${target.take(16)}?")
                .setMessage("Biblioteka zostanie zachowana. Kolejne połączenie wymaga nowego parowania.")
                .setPositiveButton("Odłącz") { _, _ -> control("forget", target) }
                .setNegativeButton("Anuluj", null).show()
        }
        column.addView(library)
        column.addView(rows)
        val prefs = getSharedPreferences("screen-v1-pairing", 0)
        val book = GrantBook(prefs)
        devices(book.peers(), book.selected())
    }

    private fun control(command: String, pin: String? = null) {
        if (command == "forget" && (pin == null || pin != displayedPin)) {
            status.text = "Wybierz urządzenie"
            return
        }
        if (!deciding.compareAndSet(false, true)) return
        controlPending = command
        sequence++ // Ignore stale success from the interrupted operation.
        status.text = "Zapisywanie decyzji…"
        journalWriter.execute {
            val prepared = runCatching { journal.prepare(command, pin) }.isSuccess
            runOnUiThread {
                signal(command)
                if (prepared) start(command)
                else {
                    controlPending = null
                    deciding.set(false)
                    running = false
                    actions.forEach { it.isEnabled = true }
                    peer.isEnabled = true
                    code.isEnabled = true
                    status.text = "Nie potwierdzono trwałego zapisu decyzji"
                }
            }
        }
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permissions, results)
        if (request == 46) status.post {
            if (foreground && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) start("enable")
            else unavailable()
        }
        if (request == 45 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            status.post { if (foreground) scan() }
    }

    @Volatile internal var previewSeen = false

    private fun scan() {
        if (runCatching { lab(true) }.isFailure) return unavailable()
        prompt = ScanDialog.open(this, { previewSeen = true }) { image ->
            if (foreground && !running) {
                acceptScan(image)
                start("pairReplica", false, true)
            }
        }
    }

    internal fun devices(pins: List<String>, selected: String?) = runOnUiThread {
        displayedPin = selected
        devices.removeAllViews()
        pins.forEach { pin ->
            devices.addView(Button(this).apply {
                text = (if (pin == selected) "✓ " else "") + "Urządzenie " + pin.take(16)
                setOnClickListener { start("select", fields = bundle("device" to pin)) }
            })
        }
    }

    private fun bundle(vararg fields: Pair<String, String>) = Bundle().apply {
        fields.forEach { (key, value) -> putString(key, value) }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (journal.pending() && deciding.compareAndSet(false, true)) start("recover")
    }

    override fun onPause() {
        foreground = false
        super.onPause()
    }

    override fun signal(reason: String) {
        cancelled = true
        prompt?.dismiss()
        discovery?.stop()
        discovery = null
        code.text.clear()
        qr.setImageDrawable(null)
        incoming?.fill(0)
        incoming = null
        abort?.invoke(reason)
    }

    internal fun activeForTest() = foreground && !cancelled
    internal fun requireForeground() = check(foreground && !cancelled && !deciding.get())
    internal fun attach(callback: (String) -> Unit) { abort = callback }
    internal fun detach() { abort = null }

    private fun lab(client: Boolean = false): LocalDiscovery {
        check(!deciding.get() && !journal.pending())
        check(Build.VERSION.SDK_INT in 34..36)
        check(Build.VERSION.SDK_INT < 36 ||
            checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") == PackageManager.PERMISSION_GRANTED)
        val prefs = getSharedPreferences("screen-v1-pairing", 0)
        check(!prefs.getBoolean("disabled", false))
        check(prefs.getInt("enabledBoot", -1) == Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT))
        check(getSharedPreferences("screen-v1-fence", 0).getString("state", "STOPPED") == "STOPPED")
        val cm = getSystemService(ConnectivityManager::class.java)
        val scope = WifiScope.select(cm, checkNotNull(cm.activeNetwork))
        if (client) check(scope.subnet.accepts(LanSubnet.literal(remote)))
        currentScope = scope
        return LocalDiscovery(getSystemService(NsdManager::class.java), scope, mainExecutor)
    }

    private fun discover() {
        discovery?.stop()
        val session = runCatching { lab() }.getOrNull() ?: return unavailable()
        discovery = session
        status.text = "Wyszukiwanie…"
        session.discover { remote, port ->
            runOnUiThread {
                if (session === discovery && foreground) {
                    peer.setText(remote)
                    status.text = "DNS-SD · $remote · $port"
                    session.stop()
                    discovery = null
                }
            }
        }
        status.postDelayed({
            if (session === discovery) {
                session.stop()
                discovery = null
                status.text = "Podaj adres ręcznie"
            }
        }, 15000)
    }

    private fun unavailable() { status.text = "Włącz synchronizację i sprawdź Wi-Fi, adres IPv4 oraz dostęp LAN (Android 14–16)" }

    internal fun acceptScan(bitmap: Bitmap) {
        check(foreground && !running)
        incoming?.fill(0)
        incoming = InvitationQr.read(bitmap)
        status.text = "Odczytano zaproszenie QR"
    }

    @Synchronized internal fun takeInvitation() = checkNotNull(incoming).also { incoming = null }

    internal fun listening(port: Int, invitation: ByteArray?) {
        val bitmap = invitation?.let(InvitationQr::render)
        runOnUiThread {
            if (!foreground || cancelled) return@runOnUiThread
            discovery?.advertise(port)
            qr.setImageBitmap(bitmap)
            status.text = "Oczekiwanie · $local"
        }
    }

    internal fun confirm(digest: String): Boolean {
        val latch = CountDownLatch(1)
        var accepted = false
        runOnUiThread {
            if (!foreground || cancelled) return@runOnUiThread latch.countDown()
            prompt = AlertDialog.Builder(this).setTitle("Potwierdź parowanie")
                .setMessage("Porównaj na obu ekranach · $digest")
                .setPositiveButton("Zatwierdź") { _, _ -> accepted = true }
                .setNegativeButton("Odrzuć", null).setOnDismissListener { latch.countDown() }.create().apply {
                    window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    show()
                }
        }
        return latch.await(25, TimeUnit.SECONDS) && accepted && foreground && !cancelled
    }

    internal fun transferred(sent: Long, received: Long) {
        counts = " · wysłano $sent · odebrano $received"
    }

    internal fun showLibrary(size: Int, records: List<LibraryRow>) = runOnUiThread {
        rows.removeAllViews()
        val visible = records.filter { it.state.status == "visible" }
        library.text = "Presety: ${visible.size} · rewizje: $size\n" +
            visible.joinToString("\n") { it.variants.single().name }
        records.forEach { row ->
            val key = row.record.takeLast(4)
            val state = row.state.status
            val args = bundle("record" to row.record, "expected" to row.state.revision)
            fun button(label: String, click: () -> Unit) {
                rows.addView(Button(this).apply {
                    text = label
                    setOnClickListener { if (!running) click() }
                })
            }
            if (state == "visible") {
                val name = row.variants.single().name
                button("Edytuj $name") {
                    val input = EditText(this).apply { setText(name); isSingleLine = true; hint = "Nazwa" }
                    val tempo = EditText(this).apply {
                        hint = "BPM"
                        inputType = InputType.TYPE_CLASS_NUMBER
                        setText(ConfigCodec.decode(row.variants.single().config).tempo.bpm.toString())
                    }
                    prompt = AlertDialog.Builder(this).setTitle("Edytuj preset").setView(panel().apply { addView(input); addView(tempo) })
                        .setNegativeButton("Anuluj", null)
                        .setPositiveButton("Zapisz") { _, _ ->
                            args.putString("name", input.text.toString())
                            args.putString("tempo", tempo.text.toString())
                            start("edit", fields = args)
                        }.show()
                }
            } else if (state.endsWith("-conflict")) {
                rows.addView(TextView(this).apply { text = "Konflikt $key" })
                row.variants.forEachIndexed { index, value ->
                    val prefix = if (state == "deletion-conflict") "Przywróć" else "Wybierz"
                    button("$prefix ${value.name} · ${ConfigCodec.decode(value.config).tempo.bpm} BPM") {
                        args.putString("choice", index.toString())
                        start("resolve", fields = args)
                    }
                }
            } else {
                rows.addView(TextView(this).apply { text = if (state == "deleted") "Usunięto $key" else "Oczekuje $key" })
                return@forEach
            }
            button("Usuń $key") {
                prompt = AlertDialog.Builder(this).setTitle("Usunąć preset $key?")
                    .setNegativeButton("Anuluj", null)
                    .setPositiveButton("Usuń") { _, _ -> start("delete", fields = args) }.show()
            }
        }
    }

    private fun start(command: String, host: Boolean = false, optical: Boolean = false, fields: Bundle = Bundle()) {
        val admin = command == "forget" || command == "disable" || command == "recover"
        if (!admin && (deciding.get() || journal.pending())) return
        if ((!foreground || running) && !admin) return
        val network = command.endsWith("Replica")
        if (command == "pairReplica" && !optical && !code.text.matches(Regex("[0-9]{6}"))) {
            status.text = "Wprowadź sześć cyfr"
            return
        }
        if (optical && !host && incoming == null) {
            status.text = "Wymagany obraz QR ze stanowiska testowego"
            return
        }
        discovery?.stop()
        discovery = if (network) runCatching { lab(!host) }.getOrNull() ?: return unavailable() else null
        if (!admin) cancelled = false
        val operation = ++sequence
        running = true
        counts = ""
        status.text = "Przetwarzanie…"
        actions.forEach { it.isEnabled = false }
        peer.isEnabled = false
        code.isEnabled = false
        val args = Bundle(fields).apply {
            putString("namespace", "screen-v1-")
            putString("syncNetworkAction", command)
            putString("host", if (host) "yes" else "no")
            putString("qr", if (optical) "yes" else "no")
            putString("bind", local)
            putString("remote", if (host) "" else remote)
            putString("code", code.text.toString())
        }
        worker.execute {
            val result = ReplicationRunner(applicationContext, args, this).runAction()
            args.clear()
            if (admin) {
                controlPending = null
                deciding.set(false)
            }
            runOnUiThread {
                if (operation != sequence) return@runOnUiThread
                discovery?.stop()
                discovery = null
                prompt?.dismiss()
                qr.setImageDrawable(null)
                code.text.clear()
                code.isEnabled = true
                peer.isEnabled = true
                running = false
                actions.forEach { it.isEnabled = true }
                status.text = when {
                    "result=PASS" in result -> "Gotowe$counts"
                    admin -> "Nie potwierdzono trwałego zapisu decyzji"
                    cancelled -> "Transfer anulowany"
                    else -> "Operacja odrzucona. Sprawdź dostęp lub ponów synchronizację."
                }
            }
        }
    }
}
