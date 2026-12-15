package s1a

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.openmetronome.sync.isolated.Frame
import org.openmetronome.sync.isolated.Route

class ChannelBindingTest {
    @Test fun oldGrantCannotSelectAnotherPolicyForTheSameAuthenticatedPeer() {
        fun id(n: Long) = UUID(0, n).toString()
        val local = id(1)
        val current = Route(id(2), id(3), id(4))
        fun read(route: Route, recipient: String = local) = authorizedFrame(
            Frame.make("REVOKE", route.peer, recipient, route.grant, route.scope).format(),
            4096, current, local
        )
        assertEquals(current, read(current).route)
        assertThrows(IllegalArgumentException::class.java) { read(current.copy(grant = id(5))) }
        assertThrows(IllegalArgumentException::class.java) { read(current.copy(scope = id(6))) }
        assertThrows(IllegalArgumentException::class.java) { read(current.copy(peer = id(7))) }
        assertThrows(IllegalArgumentException::class.java) { read(current, id(8)) }
    }
}
