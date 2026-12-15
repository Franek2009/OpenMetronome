package s1a;

import android.net.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Objects;

/** Neither the default route nor an NSD result is an authorization. */
final class WifiScope {
    final Network network;
    final LanSubnet subnet;
    private final String nic;

    private WifiScope(Network network, LanSubnet subnet, String nic) {
        this.network = network;
        this.subnet = subnet;
        this.nic = nic;
    }

    static WifiScope select(ConnectivityManager cm, Network network) {
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        LinkProperties lp = cm.getLinkProperties(network);
        Runner.require(network.equals(cm.getActiveNetwork()) && lp != null &&
            lp.getInterfaceName() != null && caps != null &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN), "Wi-Fi required");
        LanSubnet subnet = null;
        for (LinkAddress link : lp.getLinkAddresses()) {
            if (!(link.getAddress() instanceof Inet4Address)) continue;
            Runner.require(subnet == null, "ambiguous IPv4");
            subnet = new LanSubnet((Inet4Address) link.getAddress(), link.getPrefixLength());
        }
        return new WifiScope(network, Objects.requireNonNull(subnet), lp.getInterfaceName());
    }

    void verify(ConnectivityManager cm, InetAddress local, InetAddress peer) throws Exception {
        WifiScope now = select(cm, network);
        NetworkInterface iface = NetworkInterface.getByInetAddress(local);
        Runner.require(local.equals(subnet.local) && local.equals(now.subnet.local) &&
            subnet.prefix == now.subnet.prefix && nic.equals(now.nic) &&
            iface != null && iface.isUp() && nic.equals(iface.getName()), "Wi-Fi changed");
        if (peer == null) return;
        Runner.require(subnet.accepts(peer), "not a LAN peer");
        LinkProperties lp = Objects.requireNonNull(cm.getLinkProperties(network));
        boolean direct = false;
        for (RouteInfo route : lp.getRoutes()) {
            if (!route.matches(peer) || route.getDestination().getPrefixLength() < subnet.prefix) continue;
            Runner.require(!route.hasGateway() && nic.equals(route.getInterface()) &&
                route.getType() == RouteInfo.RTN_UNICAST, "indirect peer");
            direct = true;
        }
        Runner.require(direct, "no direct route");
    }
}
