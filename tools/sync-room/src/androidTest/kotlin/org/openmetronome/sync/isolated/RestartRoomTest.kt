package org.openmetronome.sync.isolated

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The external isolated-ADB runner kills the real instrumentation process at the marker. */
class RestartRoomTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val arguments = InstrumentationRegistry.getArguments()
    private val mode = arguments.getString("cut") ?: error("Run only through the dedicated crash harness")
    private val directory = File(context.cacheDir,
        "room-cut-" + (arguments.getString("fixture") ?: error("fixture required"))
            .also { require(it.matches(Regex("[a-z0-9-]{1,48}"))) })
    private fun harness() = Harness(File(directory,"alpha.sqlite"),File(directory,"beta.sqlite"))

    private fun ready() {
        File(directory,"ready").writeText(mode)
        SystemClock.sleep(60_000)
        fail("The controller did not kill the process")
    }

    @Test fun prepare() {
        check(directory.mkdir())
        harness().use { h ->
            h.configure()
            h.a.save(record,preset("Process restart",82))
            h.begin()
            val finish = h.pages()
            File(directory,"finish").writeText(finish)
            if (mode == "validated") h.validationHook = ::ready
            if (mode == "before") h.commitHook = ::ready
            h.receiver.accept(id(1),finish)
            ready() // after COMMIT, before the sender receives ACK
        }
    }

    @Test fun recover() = harness().use { h ->
        assertNull(h.a.dao.cursor("out",routeAB.binding(1,1)))
        assertEquals(if (mode == "after") "visible" else "missing",h.b.project(record).status)
        val finish = File(directory,"finish").readText()
        val ack = requireNotNull(h.receiver.accept(id(1),finish))
        h.sender.accept(id(2),ack)
        assertEquals("Process restart",h.b.project(record).values.single().name)
        assertEquals(1,h.b.dao.history(record).size)
        assertEquals(1L,h.a.dao.cursor("out",routeAB.binding(1,1))?.size)
    }
}
