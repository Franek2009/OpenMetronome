package s1a

import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/** Hints only. Neither service name nor address authorizes a pairing or transfer. */
@Suppress("DEPRECATION")
internal class LocalDiscovery(private val nsd: NsdManager, private val wifi: Network) {
    private val type = "_omdev._tcp."
    private var registration: NsdManager.RegistrationListener? = null
    private var search: NsdManager.DiscoveryListener? = null

    fun advertise(port: Int) {
        val listener = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        }
        nsd.registerService(NsdServiceInfo().apply {
            serviceName = "OM-" + java.util.UUID.randomUUID().toString().take(8)
            serviceType = type
            network = wifi
            this.port = port
        }, NsdManager.PROTOCOL_DNS_SD, listener)
        registration = listener
    }

    fun discover(expected: String, found: (Int) -> Unit) {
        var resolving = false
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) = Unit
            override fun onDiscoveryStopped(t: String) = Unit
            override fun onStartDiscoveryFailed(t: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(t: String, error: Int) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (resolving || search !== this || info.network != wifi || !info.serviceName.startsWith("OM-")) return
                resolving = true
                val active = this
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo, code: Int) { resolving = false }
                    override fun onServiceResolved(service: NsdServiceInfo) {
                        resolving = false
                        if (search === active && service.network == wifi &&
                            service.hostAddresses.any { it.hostAddress == expected } &&
                            service.port in setOf(Runner.BOOT, Runner.SYNC)) found(service.port)
                    }
                })
            }
        }
        search = listener
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun stop() {
        search?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        registration?.let { runCatching { nsd.unregisterService(it) } }
        search = null
        registration = null
    }
}
