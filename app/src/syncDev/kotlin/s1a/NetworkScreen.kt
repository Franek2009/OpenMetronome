package s1a

import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.widget.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Private lab only. No deep links, saved invitations, automatic pairing or background discovery. */
class NetworkScreen : GateWindow() {
    private val local = if (Build.VERSION.SDK_INT == 35) "10.0.2.16" else "10.0.2.17"
    private val remote = if (Build.VERSION.SDK_INT == 35) "10.0.2.17" else "10.0.2.16"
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
        column.addView(qr)
        column.addView(peer.apply { hint = "Adres drugiego emulatora"; isSaveEnabled = false })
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
        action("Połącz przez QR") { start("pairReplica", false, true) }
        action("Przyjmij synchronizację") { start("transferReplica", true) }
        action("Synchronizuj") { start("transferReplica") }
        action("Dodaj preset testowy") { start("add") }
        action("Odśwież bibliotekę") { start("library") }
        column.addView(Button(this).apply {
            text = "Zatrzymaj"
            setOnClickListener { signal("disable") }
        })
        action("Cofnij zaufanie") {
            prompt = AlertDialog.Builder(this).setTitle("Odłączyć urządzenie?")
                .setMessage("Biblioteka zostanie zachowana. Kolejne połączenie wymaga nowego parowania.")
                .setPositiveButton("Odłącz") { _, _ -> start("forget") }
                .setNegativeButton("Anuluj", null).show()
        }
        column.addView(library)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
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

    internal fun requireForeground() = check(foreground && !cancelled)
    internal fun attach(callback: (String) -> Unit) { abort = callback }
    internal fun detach() { abort = null }

    private fun lab(): LocalDiscovery {
        check(Build.HARDWARE == "ranchu" && Build.VERSION.SDK_INT in 35..36)
        check(Build.VERSION.SDK_INT == 35 ||
            checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") == PackageManager.PERMISSION_GRANTED)
        val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT)
        check(File(noBackupFilesDir, "lab-boot").readText().trim() == boot.toString())
        val cm = getSystemService(ConnectivityManager::class.java)
        val wifi = checkNotNull(cm.activeNetwork)
        check(cm.getNetworkCapabilities(wifi)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
        check(cm.getLinkProperties(wifi)?.linkAddresses?.any { it.address.hostAddress == local } == true)
        return LocalDiscovery(getSystemService(NsdManager::class.java), wifi)
    }

    private fun discover() {
        discovery?.stop()
        val session = runCatching { lab() }.getOrNull() ?: return unavailable()
        discovery = session
        status.text = "Wyszukiwanie…"
        session.discover(remote) { port ->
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

    private fun unavailable() { status.text = "Sprawdź izolację laboratorium, Wi-Fi i dostęp LAN" }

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

    internal fun showLibrary(size: Int, names: List<String>) = runOnUiThread {
        library.text = "Presety: ${names.size} · rewizje: $size\n" + names.joinToString("\n")
    }

    private fun start(command: String, host: Boolean = false, optical: Boolean = false) {
        if (!foreground || running) return
        val network = command.endsWith("Replica")
        if (network && !host && peer.text.toString() != remote) return unavailable()
        if (command == "pairReplica" && !optical && !code.text.matches(Regex("[0-9]{6}"))) {
            status.text = "Wprowadź sześć cyfr"
            return
        }
        if (optical && !host && incoming == null) {
            status.text = "Wymagany obraz QR ze stanowiska testowego"
            return
        }
        discovery?.stop()
        discovery = if (network) runCatching { lab() }.getOrNull() ?: return unavailable() else null
        cancelled = false
        running = true
        counts = ""
        status.text = "Przetwarzanie…"
        actions.forEach { it.isEnabled = false }
        peer.isEnabled = false
        code.isEnabled = false
        val args = Bundle().apply {
            putString("namespace", "screen-v1-")
            putString("syncNetworkAction", command)
            putString("host", if (host) "yes" else "no")
            putString("qr", if (optical) "yes" else "no")
            putString("bind", local)
            putString("remote", remote)
            putString("code", code.text.toString())
        }
        Thread({
            val result = ReplicationRunner(applicationContext, args, this).runAction()
            args.clear()
            runOnUiThread {
                discovery?.stop()
                discovery = null
                prompt?.dismiss()
                qr.setImageDrawable(null)
                code.text.clear()
                code.isEnabled = true
                peer.isEnabled = true
                running = false
                actions.forEach { it.isEnabled = true }
                status.text = if ("result=PASS" in result) "Gotowe$counts" else
                    "Operacja odrzucona. Przy blokadzie po przerwaniu cofnij zaufanie i sparuj ponownie."
            }
        }, "sync-dev-operation").start()
    }
}
