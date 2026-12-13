package lab;

import android.app.Instrumentation;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded direct TCP and DNS-SD checks, independent of pairing and replication. */
public final class LanProbe extends Instrumentation {
    private static final String TYPE = "_om-s1lab._tcp.";
    private static final int PORT = 24317;
    private Bundle args;

    @Override public void onCreate(Bundle b) { super.onCreate(b); args = b; start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            String name = required("fixture");
            check(name.matches("lab-[a-z0-9-]{1,48}"), "fixture");
            String outcome;
            switch (required("mode")) {
                case "listen": outcome = listen(name); break;
                case "connect": outcome = connect(name); break;
                case "announce": outcome = announce(name); break;
                case "discover": outcome = discover(name); break;
                default: throw new IllegalArgumentException("mode");
            }
            result.putString("stream", "result=" + outcome + "\n");
            finish(-1, result);
        } catch (Exception error) {
            result.putString("stream", "error=" + error.getClass().getSimpleName() + ": " + error.getMessage() + "\n");
            finish(0, result);
        }
    }

    private String required(String key) {
        String value = args.getString(key);
        check(value != null, key);
        return value;
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException(detail);
    }

    private InetAddress address() throws Exception {
        String ip = required("address");
        check(ip.matches("(10\\.0\\.2|192\\.168\\.23[0-9])\\.\\d{1,3}"), "test Wi-Fi IPv4 required");
        return InetAddress.getByName(ip);
    }

    private void ready() {
        Bundle status = new Bundle();
        status.putString("lab", "READY");
        sendStatus(2, status);
    }

    private String listen(String name) throws Exception {
        try (ServerSocket listener = new ServerSocket()) {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(address(), PORT));
            listener.setSoTimeout(7500);
            ready();
            try (Socket peer = listener.accept()) {
                peer.setSoTimeout(2500);
                check(name.equals(new DataInputStream(peer.getInputStream()).readUTF()), "unexpected fixture");
                new DataOutputStream(peer.getOutputStream()).writeUTF(name);
                return "tcp-exchanged";
            } catch (SocketTimeoutException error) {
                if (!"blocked".equals(args.getString("expect"))) throw error;
                return "tcp-no-inbound";
            }
        }
    }

    private String connect(String name) throws Exception {
        try (Socket socket = new Socket()) {
            try {
                socket.connect(new InetSocketAddress(address(), PORT), 2500);
            } catch (SocketTimeoutException | SocketException error) {
                if (!"blocked".equals(args.getString("expect"))) throw error;
                return "tcp-blocked-" + error.getClass().getSimpleName();
            }
            socket.setSoTimeout(2500);
            new DataOutputStream(socket.getOutputStream()).writeUTF(name);
            check(name.equals(new DataInputStream(socket.getInputStream()).readUTF()), "unexpected echo");
            check(!"blocked".equals(args.getString("expect")), "TCP unexpectedly admitted");
            return "tcp-exchanged";
        }
    }

    private int servicePort() {
        return "yes".equals(args.getString("candidate")) ? 43523 : PORT;
    }

    private String serviceType() {
        return "yes".equals(args.getString("candidate")) ? "_openmetronome._tcp." : TYPE;
    }

    private String announce(String name) throws Exception {
        NsdManager nsd = (NsdManager) getTargetContext().getSystemService(Context.NSD_SERVICE);
        CountDownLatch observed = new CountDownLatch(1);
        AtomicBoolean registered = new AtomicBoolean();
        NsdServiceInfo service = new NsdServiceInfo();
        service.setServiceType(serviceType());
        service.setServiceName(name);
        service.setPort(servicePort());
        NsdManager.RegistrationListener callback = new NsdManager.RegistrationListener() {
            public void onServiceRegistered(NsdServiceInfo info) {
                registered.set(name.equals(info.getServiceName()));
                observed.countDown();
            }
            public void onRegistrationFailed(NsdServiceInfo info, int error) { observed.countDown(); }
            public void onServiceUnregistered(NsdServiceInfo info) {}
            public void onUnregistrationFailed(NsdServiceInfo info, int error) {}
        };
        nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, callback);
        try {
            check(observed.await(5, TimeUnit.SECONDS) && registered.get(), "registration");
            ready();
            Thread.sleep(9500);
            return "nsd-registered";
        } finally {
            nsd.unregisterService(callback);
        }
    }

    private String discover(String name) throws Exception {
        NsdManager nsd = (NsdManager) getTargetContext().getSystemService(Context.NSD_SERVICE);
        CountDownLatch observed = new CountDownLatch(1);
        AtomicBoolean resolving = new AtomicBoolean();
        AtomicReference<String> result = new AtomicReference<>();
        InetAddress expected = address();
        NsdManager.DiscoveryListener callback = new NsdManager.DiscoveryListener() {
            public void onDiscoveryStarted(String type) {}
            public void onDiscoveryStopped(String type) {}
            public void onStartDiscoveryFailed(String type, int error) {
                result.set("discovery-denied-" + error);
                observed.countDown();
            }
            public void onStopDiscoveryFailed(String type, int error) {}
            public void onServiceLost(NsdServiceInfo info) {}
            public void onServiceFound(NsdServiceInfo info) {
                if (!name.equals(info.getServiceName()) || !resolving.compareAndSet(false, true)) return;
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    public void onResolveFailed(NsdServiceInfo service, int error) {
                        result.set("resolution-denied-" + error);
                        observed.countDown();
                    }
                    public void onServiceResolved(NsdServiceInfo service) {
                        boolean valid = service.getPort() == servicePort() && expected.equals(service.getHost());
                        if (android.os.Build.VERSION.SDK_INT >= 34) {
                            valid = service.getPort() == servicePort() && service.getHostAddresses().contains(expected);
                        }
                        result.set(valid ? "nsd-resolved" : "incorrect-service");
                        observed.countDown();
                    }
                });
            }
        };
        try {
            nsd.discoverServices(serviceType(), NsdManager.PROTOCOL_DNS_SD, callback);
        } catch (SecurityException error) {
            check("blocked".equals(args.getString("expect")), "discovery permission");
            return "nsd-blocked-SecurityException";
        }
        try {
            observed.await(7000, TimeUnit.MILLISECONDS);
            String outcome = result.get();
            if ("blocked".equals(args.getString("expect"))) {
                check(!"nsd-resolved".equals(outcome) && !"incorrect-service".equals(outcome), "NSD unexpectedly admitted");
                return "nsd-blocked-" + (outcome == null ? "timeout" : outcome);
            }
            check("nsd-resolved".equals(outcome), "discovery outcome " + outcome);
            return outcome;
        } finally {
            try { nsd.stopServiceDiscovery(callback); } catch (IllegalArgumentException ignored) {}
        }
    }
}
