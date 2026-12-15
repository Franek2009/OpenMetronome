package s1a

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class GrantBookTest {
    @Test fun independentlySelectedPeersAndRegrantSurviveReopening() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = "grant-test-" + UUID.randomUUID()
        val prefs = ctx.getSharedPreferences(fixture, 0)
        try {
            val book = GrantBook(prefs)
            fun pair(pin: String, sid: String) {
                check(prefs.edit().putString("state","ACTIVE").putString("pin",pin)
                    .putString("sid",sid).putInt("role",1).putString("hash","c".repeat(64)).commit())
                book.promote()
            }
            val a = "a".repeat(64)
            val b = "b".repeat(64)
            pair(a,"1".repeat(32))
            val old = book.grant(a)
            pair(b,"2".repeat(32))
            val kept = book.grant(b)
            book.select(a)
            val reopened = GrantBook(prefs)
            assertEquals(a, reopened.selected())
            assertEquals(listOf(a,b), reopened.peers())
            reopened.revoke(a)
            assertThrows(IllegalStateException::class.java) { reopened.grant(a) }
            assertNull(reopened.selected())
            pair(a,"3".repeat(32))
            assertNotEquals(old, book.grant(a))
            assertEquals(kept, book.grant(b))
        } finally {
            ctx.deleteSharedPreferences(fixture)
        }
    }
}
