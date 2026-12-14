package s1a

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReplicationNetworkTest {
    @Test
    fun runIsolatedNetworkAction() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.containsKey("syncNetworkAction"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val evidence = ReplicationRunner(instrumentation.targetContext, arguments).runAction()
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", evidence) })
    }
}
