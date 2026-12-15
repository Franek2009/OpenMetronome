package s1a

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Pairing input crosses the lab via two private FIFOs. No credential in argv or logs. */
class ScreenExchangeTest {
    @Test fun exchange() {
        val mode = InstrumentationRegistry.getArguments().getString("screenAction")
        assumeTrue(mode in listOf("reconcile", "camera", "conflict", "resolve", "delete", "tomb", "lost", "retry", "cancel", "background", "offline", "lateRevoke", "disabled", "revoked", "resume", "pcm", "regrant", "forget", "number", "qr", "first", "delta", "empty", "verify"))
        val host = Build.VERSION.SDK_INT == 35
        val instrument = InstrumentationRegistry.getInstrumentation()
        val pipe = File(instrument.targetContext.noBackupFilesDir, "input-pipe")
        val audio = if (mode == "pcm" && host) SilentPlayback() else null
        try {
            runScreen(mode, host, audio, instrument, pipe)
        } finally {
            audio?.close()
        }
    }

    private fun runScreen(mode: String?, host: Boolean, audio: SilentPlayback?,
                          instrument: android.app.Instrumentation, pipe: File) {
        ActivityScenario.launch(NetworkScreen::class.java).use { activity ->
            fun waitFor(label: String, condition: (NetworkScreen) -> Boolean) {
                val end = SystemClock.elapsedRealtime() + 26000
                while (SystemClock.elapsedRealtime() < end) {
                    var ok = false
                    activity.onActivity { ok = condition(it) }
                    if (ok) return
                    SystemClock.sleep(80)
                }
                error("Missing screen state: $label")
            }
            fun texts(screen: NetworkScreen) =
                (screen.window.decorView as ViewGroup).descendants.filterIsInstance<TextView>()
            fun click(label: String) = activity.onActivity { screen ->
                val view = texts(screen).filterIsInstance<Button>().single { it.text.toString() == label }
                check(view.isEnabled && view.performClick())
            }
            fun expect(label: String) = waitFor(label) { screen ->
                check(texts(screen).none { it.text.startsWith("Operacja odrzucona") }) { "Rejected at $label" }
                texts(screen).any { it.text.startsWith(label) }
            }
            fun findHost() {
                click("Znajdź w sieci")
                expect("DNS-SD · 10.0.2.16")
            }
            fun positive() = activity.onActivity { it.prompt!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick() }
            fun screenshot(name: String) {
                instrument.waitForIdleSync()
                activity.onActivity { screen ->
                    check(screen.code.text.isEmpty() && screen.qr.drawable == null && screen.prompt?.isShowing != true)
                    val content = ((screen.window.decorView as ViewGroup).descendants
                        .filterIsInstance<android.widget.ScrollView>().first().getChildAt(0))
                    val image = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(image)
                    val background = screen.window.decorView.background.constantState!!.newDrawable()
                    background.setBounds(0, 0, image.width, image.height)
                    background.draw(canvas)
                    content.draw(canvas)
                    File(screen.cacheDir, "$name.png").outputStream().use {
                        check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                    image.recycle()
                }
            }
            fun transfer() {
                if (!host) findHost()
                click(if (host) "Przyjmij synchronizację" else "Synchronizuj")
            }
            fun reload() {
                click("Odśwież bibliotekę")
                expect("Gotowe")
            }
            fun rename(from: String, to: String) {
                click("Edytuj $from")
                activity.onActivity {
                    val dialog = it.prompt!!
                    val fields = (dialog.window!!.decorView as ViewGroup).descendants.filterIsInstance<android.widget.EditText>().toList()
                    fields.first().setText(to)
                    fields.last().setText(if (host) "81" else "92")
                }
                positive()
                expect("Gotowe")
                expect("Edytuj $to")
            }
            if (mode == "pcm") {
                if (host) {
                    reload()
                    rename("Preset syntetyczny 3", "Podczas gry")
                    activity.onActivity { it.beforeAck = { checkNotNull(audio).stopAndCheck() } }
                }
                transfer()
                expect("Gotowe ·")
                reload()
                expect("Edytuj Podczas gry")
                if (host) check(checkNotNull(audio).saved)
                return@use
            }
            if (mode == "conflict") {
                reload()
                rename("Preset syntetyczny 1", if (host) "Alfa" else "Beta")
                transfer()
                expect("Gotowe · wysłano 1 · odebrano 1")
                reload()
                expect("Konflikt 0064")
                expect("Wybierz Alfa")
                expect("Wybierz Beta")
                screenshot("conflict")
                return@use
            }
            if (mode == "resolve" || mode == "delete" || mode == "tomb") {
                reload()
                if (host && mode == "resolve") {
                    click("Wybierz Alfa · 81 BPM")
                    expect("Gotowe")
                }
                if (!host && mode == "delete") {
                    click("Usuń 0064")
                    positive()
                    expect("Gotowe")
                }
                transfer()
                expect(if (mode == "tomb") "Gotowe · wysłano 0 · odebrano 0" else "Gotowe ·")
                reload()
                expect(if (mode == "resolve") "Edytuj Alfa" else "Usunięto 0064")
                if (mode != "delete") screenshot(mode!!)
                return@use
            }
            if (mode == "lost" || mode == "retry") {
                if (mode == "lost" && host) {
                    reload()
                    rename("Preset syntetyczny 2", "Po przerwie")
                } else if (mode == "lost") {
                    activity.onActivity { it.beforeAck = { throw java.io.IOException("Controlled ACK loss") } }
                }
                transfer()
                if (mode == "lost") {
                    waitFor("failed transfer") { ui -> texts(ui).any { it.text.startsWith("Operacja odrzucona") } }
                } else expect("Gotowe ·")
                reload()
                expect("Edytuj Po przerwie")
                expect("Presety: 3 · rewizje: 9")
                return@use
            }
            if (mode in listOf("cancel", "background", "offline", "lateRevoke")) {
                val atAck = java.util.concurrent.CountDownLatch(1)
                val resume = java.util.concurrent.CountDownLatch(1)
                if (!host) activity.onActivity { screen ->
                    screen.beforeAck = {
                        atAck.countDown()
                        if (mode == "offline") {
                            android.util.Log.i("ScreenFlow", "network_cut_ready")
                            val end = SystemClock.elapsedRealtime() + 7000
                            while (screen.activeForTest() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(30)
                        } else check(resume.await(7, java.util.concurrent.TimeUnit.SECONDS))
                    }
                }
                transfer()
                if (!host) {
                    check(atAck.await(15, java.util.concurrent.TimeUnit.SECONDS))
                    when (mode) {
                        "background" -> activity.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                        "offline" -> Unit
                        else -> {
                            click("Anuluj transfer")
                            if (mode == "lateRevoke") {
                                click("Cofnij zaufanie")
                                positive()
                            }
                        }
                    }
                    resume.countDown()
                    if (mode == "background") activity.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    expect(if (mode == "lateRevoke") "Gotowe" else "Transfer anulowany")
                } else waitFor("remote cut") { ui -> texts(ui).any { it.text.startsWith("Operacja odrzucona") } }
                return@use
            }
            if (mode == "reconcile") {
                transfer()
                expect("Gotowe ·")
                reload()
                expect("Presety: 3 · rewizje: 10")
                expect("Usunięto 0064")
                expect("Edytuj Po przerwie")
                expect("Edytuj Podczas gry")
                screenshot("reconcile")
                return@use
            }
            if (mode == "camera") {
                activity.onActivity { screen ->
                    texts(screen).filterIsInstance<android.widget.EditText>().first().setText(
                        if (host) "10.0.2.17" else "10.0.2.16")
                }
                click("Połącz przez QR")
                waitFor("camera preview") { it.previewSeen }
                activity.onActivity { it.prompt!!.dismiss() }
                return@use
            }
            if (mode == "disabled" || mode == "revoked") {
                if (mode == "disabled") {
                    click("Wyłącz synchronizację")
                    expect("Gotowe")
                }
                click("Przyjmij synchronizację")
                waitFor("denied") { ui -> texts(ui).any {
                    it.text.startsWith(if (mode == "disabled") "Włącz synchronizację i sprawdź" else "Operacja odrzucona")
                } }
                return@use
            }
            if (mode == "resume") {
                click("Włącz synchronizację")
                expect("Gotowe")
                transfer()
                expect("Gotowe · wysłano 0 · odebrano 0")
                return@use
            }
            if (mode == "forget") {
                click("Cofnij zaufanie")
                activity.onActivity { it.prompt!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick() }
                expect("Gotowe")
                return@use
            }
            if (mode == "number" || mode == "qr") {
                click("Włącz synchronizację")
                expect("Gotowe")
                if (host) {
                    click(if (mode == "number") "Zaproś kodem" else "Pokaż QR")
                    expect("Oczekiwanie")
                    pipe.outputStream().use { out ->
                        activity.onActivity {
                            if (mode == "number") out.write(it.code.text.toString().toByteArray())
                            else check((it.qr.drawable as BitmapDrawable).bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                        }
                    }
                } else {
                    val data = pipe.inputStream().use { it.readBytes() }
                    check(data.isNotEmpty() && data.size <= 65536)
                    findHost()
                    activity.onActivity {
                        if (mode == "number") it.code.setText(data.decodeToString())
                        else it.acceptScan(BitmapFactory.decodeByteArray(data, 0, data.size))
                    }
                    data.fill(0)
                    click(if (mode == "number") "Połącz kodem" else "Połącz przez QR")
                }
                waitFor("mutual consent") { it.prompt?.isShowing == true }
                activity.onActivity { it.prompt!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick() }
                expect("Gotowe")
                return@use
            }
            if (mode == "first" || mode == "delta") {
                click("Dodaj preset testowy")
                expect("Gotowe")
            }
            if (mode != "verify") {
                if (!host) findHost()
                click(if (host) "Przyjmij synchronizację" else "Synchronizuj")
                val n = when (mode) { "empty" -> 0; "regrant" -> 2; else -> 1 }
                expect("Gotowe · wysłano $n · odebrano $n")
            }
            click("Odśwież bibliotekę")
            val total = if (mode == "first") 2 else 4
            expect("Presety: $total · rewizje: $total\n" +
                (1..total).joinToString("\n") { "Preset syntetyczny $it" })
        }
    }
}
