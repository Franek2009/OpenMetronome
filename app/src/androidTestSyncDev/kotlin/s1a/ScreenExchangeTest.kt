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
        assumeTrue(mode in listOf("regrant", "forget", "number", "qr", "first", "delta", "empty", "verify"))
        val host = Build.VERSION.SDK_INT == 35
        val instrument = InstrumentationRegistry.getInstrumentation()
        val pipe = File(instrument.targetContext.noBackupFilesDir, "input-pipe")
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
            if (mode == "forget") {
                click("Cofnij zaufanie")
                activity.onActivity { it.prompt!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick() }
                expect("Gotowe")
                return@use
            }
            if (mode == "number" || mode == "qr") {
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
