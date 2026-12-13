package s1a;

import android.os.Build;
import android.os.SystemClock;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.OutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;

import static s1a.Runner.require;

/** Real Android-provider checks on one verified AVD, without a network peer outside the fixture. */
final class TransportReview {
    private final Runner runner;
    TransportReview(Runner runner) { this.runner = runner; }

    private static InetAddress loopback() throws IOException { return InetAddress.getByName("127.0.0.1"); }

    void deadlines() throws Exception {
        Runner.Identity identity = runner.new Identity("s1b-loopback-deadline", false);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (ServerSocket server = new ServerSocket(0, 1, loopback())) {
            CountDownLatch ended = new CountDownLatch(1);
            Future<?> peer = worker.submit(() -> {
                try (Socket accepted = server.accept()) { return ended.await(3000, TimeUnit.MILLISECONDS); }
            });
            runner.pairing = new Deadline(SystemClock::elapsedRealtime, 650);
            long start = SystemClock.elapsedRealtime();
            try {
                runner.socket(false, server.getLocalPort(), identity, identity.pin, true).close();
                throw new IllegalStateException("withheld handshake unexpectedly completed");
            } catch (IOException expected) {
                long time = SystemClock.elapsedRealtime() - start;
                require(time >= 450 && time < 1900, "absolute handshake deadline: " + time);
                runner.note("conscrypt_handshake_deadline_ms=" + time);
            } finally {
                runner.pairing = null;
                ended.countDown();
                peer.get(3, TimeUnit.SECONDS);
            }
            try (Socket reader = new Socket(loopback(), server.getLocalPort()); Socket writer = server.accept()) {
                reader.setSoTimeout(2500);
                Future<?> partial = worker.submit(() -> {
                    try {
                        DataOutputStream bytes = new DataOutputStream(writer.getOutputStream());
                        bytes.writeInt(64);
                        for (int i = 0; i < 10; i++) {
                            bytes.writeByte(0);
                            bytes.flush();
                            Thread.sleep(100);
                        }
                    } catch (IOException closed) {
                        // This fixed loopback writer is closed when the reader reaches its deadline.
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                    }
                });
                long then = SystemClock.elapsedRealtime();
                Deadline limit = new Deadline(SystemClock::elapsedRealtime, 600);
                try (Deadline.Registration timer = limit.abortAtDeadline(runner.deadlines, reader)) {
                    Runner.wire(reader);
                    throw new IllegalStateException("partial frame unexpectedly completed");
                } catch (IOException expected) {
                    long time = SystemClock.elapsedRealtime() - then;
                    require(time >= 450 && time < 1900, "absolute frame deadline: " + time);
                    runner.note("frame_deadline_ms=" + time);
                } finally {
                    partial.cancel(true);
                }
            }
            try (Socket reader = new Socket(loopback(), server.getLocalPort()); Socket writer = server.accept()) {
                reader.setSoTimeout(500);
                new DataOutputStream(writer.getOutputStream()).writeInt(4097);
                try {
                    Runner.wire(reader);
                    throw new AssertionError("oversized frame unexpectedly accepted");
                } catch (IllegalStateException expected) {
                    require("frame-limit".equals(expected.getMessage()), "expected frame budget rejection");
                    runner.note("frame_limit_rejected_before_body");
                }
            }
        } finally {
            worker.shutdownNow();
        }
    }

    private SSLContext context(Runner.Identity identity, Runner.Pins pins) throws Exception {
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(new KeyManager[]{identity}, new TrustManager[]{pins}, Runner.RNG);
        ssl.getClientSessionContext().setSessionCacheSize(8);
        ssl.getServerSessionContext().setSessionCacheSize(8);
        return ssl;
    }

    private void configure(SSLSocket socket, boolean host, boolean reuse) throws Exception {
        socket.setSoTimeout(3000);
        runner.configure(socket, host, true);
        if (reuse && Build.VERSION.SDK_INT >= 29 && android.net.ssl.SSLSockets.isSupportedSocket(socket)) {
            android.net.ssl.SSLSockets.setUseSessionTickets(socket, true);
        }
    }

    void cachedTls() throws Exception {
        String version = runner.option("tls", "TLSv1.2");
        Runner.Identity serverKey = runner.new Identity("s1b-cache-server", false);
        Runner.Identity clientKey = runner.new Identity("s1b-cache-client", false);
        Runner.Pins serverPins = runner.new Pins(clientKey.pin);
        Runner.Pins clientPins = runner.new Pins(serverKey.pin);
        SSLContext host = context(serverKey, serverPins), peer = context(clientKey, clientPins);
        runner.note("cache_provider=" + host.getProvider().getName() + " protocol=" + version);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        SessionFence gate = new SessionFence(Runnable::run);
        try (SSLServerSocket server = (SSLServerSocket) host.getServerSocketFactory().createServerSocket(0, 1, loopback())) {
            server.setSoTimeout(4200);
            Future<SocketResult> outcome = worker.submit(() -> {
                byte[] original;
                try (SSLSocket connection = (SSLSocket) server.accept()) {
                    configure(connection, true, true);
                    connection.startHandshake();
                    original = connection.getSession().getId();
                    require(gate.beginWrite() && gate.beginAck(), "active control grant");
                    connection.getOutputStream().write(42);
                    require(connection.getInputStream().read() == 42, "fixture control");
                    gate.finishRecord();
                }
                gate.close();
                try (SSLSocket connection = (SSLSocket) server.accept()) {
                    configure(connection, true, true);
                    connection.setEnableSessionCreation(false);
                    connection.startHandshake();
                    require(!gate.beginWrite() && !gate.beginAck(), "resumed TLS must not reopen grant");
                    return new SocketResult(true, Arrays.equals(original, connection.getSession().getId()));
                } catch (IOException | IllegalStateException declined) {
                    if (declined instanceof IllegalStateException) {
                        require("SSL Session may not be created".equals(declined.getMessage()), "unexpected fixture error");
                    }
                    require(!gate.beginWrite() && !gate.beginAck(), "closed grant");
                    return new SocketResult(false, false);
                }
            });
            byte[] original;
            try (SSLSocket connection = (SSLSocket) peer.getSocketFactory().createSocket("127.0.0.1", server.getLocalPort())) {
                configure(connection, false, true);
                connection.startHandshake();
                original = connection.getSession().getId();
                require(connection.getInputStream().read() == 42, "control record expected");
                connection.getOutputStream().write(42);
                require(connection.getInputStream().read() == -1, "unexpected trailing record");
            }
            SocketResult client;
            try (SSLSocket connection = (SSLSocket) peer.getSocketFactory().createSocket("127.0.0.1", server.getLocalPort())) {
                configure(connection, false, true);
                connection.setEnableSessionCreation(false);
                connection.startHandshake();
                client = new SocketResult(true, Arrays.equals(original, connection.getSession().getId()));
                require(connection.getInputStream().read() == -1, "record under closed grant");
            } catch (IOException | IllegalStateException declined) {
                if (declined instanceof IllegalStateException) {
                    require("SSL Session may not be created".equals(declined.getMessage()), "unexpected fixture error");
                }
                client = new SocketResult(false, false);
            }
            SocketResult serverResult = outcome.get(6, TimeUnit.SECONDS);
            require(serverPins.validations == 1 && clientPins.validations == 1, "cache trial unexpectedly issued new validations");
            boolean resumed = client.connected && serverResult.connected &&
                (!"TLSv1.2".equals(version) || client.sameId && serverResult.sameId);
            runner.note("cached_resume=" + (resumed ? "CONFIRMED" : "NOT_FORCED") + " authenticated_records_after_close=0");
        } finally {
            worker.shutdownNow();
        }
    }

    void corruptedRecord() throws Exception {
        Runner.Identity serverKey = runner.new Identity("s1b-integrity-server", false);
        Runner.Identity clientKey = runner.new Identity("s1b-integrity-client", false);
        Runner.Pins serverPins = runner.new Pins(clientKey.pin), clientPins = runner.new Pins(serverKey.pin);
        SSLContext host = context(serverKey, serverPins), peer = context(clientKey, clientPins);
        ExecutorService worker = Executors.newFixedThreadPool(3);
        AtomicBoolean corruptNext = new AtomicBoolean(), corrupted = new AtomicBoolean();
        try (SSLServerSocket server = (SSLServerSocket) host.getServerSocketFactory().createServerSocket(0, 1, loopback());
             ServerSocket relay = new ServerSocket(0, 1, loopback())) {
            server.setSoTimeout(3500);
            relay.setSoTimeout(3500);
            Future<Boolean> receiver = worker.submit(() -> {
                try (SSLSocket connection = (SSLSocket) server.accept()) {
                    configure(connection, true, false);
                    connection.startHandshake();
                    require(connection.getInputStream().read() == 42, "fixture positive record");
                    connection.getOutputStream().write(42);
                    connection.getOutputStream().flush();
                    boolean rejected = false;
                    try {
                        connection.getInputStream().read();
                    } catch (SSLException integrityError) {
                        rejected = true;
                    }
                    return rejected;
                }
            });
            try (SSLSocket client = (SSLSocket) peer.getSocketFactory().createSocket("127.0.0.1", relay.getLocalPort());
                 Socket in = relay.accept(); Socket out = new Socket(loopback(), server.getLocalPort())) {
                in.setSoTimeout(3500);
                out.setSoTimeout(3500);
                Future<?> uplink = worker.submit(() -> passFixtureRecords(in, out, corruptNext, corrupted));
                Future<?> downlink = worker.submit(() -> passFixtureRecords(out, in, new AtomicBoolean(), new AtomicBoolean()));
                try {
                    configure(client, false, false);
                    client.startHandshake();
                    client.getOutputStream().write(42);
                    client.getOutputStream().flush();
                    require(client.getInputStream().read() == 42, "positive ACK through fixture");
                    corruptNext.set(true);
                    client.getOutputStream().write(43);
                    client.getOutputStream().flush();
                    try {
                        require(client.getInputStream().read() == -1, "damaged record acknowledged");
                    } catch (SSLException expected) {
                        // Conscrypt can send a fatal TLS alert to the synthetic sender.
                    }
                    require(receiver.get(5, TimeUnit.SECONDS) && corrupted.get(), "receiver must reject damaged ciphertext");
                    require(serverPins.validations == 1 && clientPins.validations == 1, "mTLS control");
                    runner.note("record_provider=" + host.getProvider().getName() +
                        " positive_record=1 damaged_record=REJECTED damaged_ACK=0");
                } finally {
                    uplink.cancel(true);
                    downlink.cancel(true);
                }
            }
        } finally {
            worker.shutdownNow();
        }
    }

    /** One bounded, synthetic session on the guarded three-emulator network. */
    void lanFixture() throws Exception {
        require(android.os.Build.VERSION.SDK_INT == 35 && "ranchu".equals(android.os.Build.HARDWARE),
            "private API 35 emulator required");
        InetAddress local = runner.endpoint("bind"), remote = runner.endpoint("remote");
        require(labAddress(local) && labAddress(remote) && !local.equals(remote), "private fixture addresses");
        ExecutorService worker = Executors.newSingleThreadExecutor();
        AtomicBoolean altered = new AtomicBoolean();
        try (ServerSocket listener = new ServerSocket()) {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(local, Runner.SYNC), 1);
            listener.setSoTimeout(7000);
            android.util.Log.i("S1bGate", "relay_ready");
            try (Socket downstream = listener.accept(); Socket upstream = new Socket()) {
                upstream.connect(new InetSocketAddress(remote, Runner.SYNC), 2500);
                downstream.setSoTimeout(6500);
                upstream.setSoTimeout(6500);
                Future<?> response = worker.submit(() -> passFixtureRecords(
                    upstream, downstream, new AtomicBoolean(), new AtomicBoolean()));
                passFixtureRecords(downstream, upstream, new AtomicBoolean(runner.flag("damage")), altered);
                response.get(7, TimeUnit.SECONDS);
            }
            require(runner.flag("damage") == altered.get(), "unexpected fixture record count");
            runner.note("fixture_forwarded damage_injected=" + altered.get());
        } finally {
            worker.shutdownNow();
        }
    }

    void holdFixture() throws Exception {
        require(Build.VERSION.SDK_INT == 35 && "ranchu".equals(Build.HARDWARE), "private API 35 emulator required");
        InetAddress remote = runner.endpoint("remote");
        require(labAddress(remote), "private fixture address");
        try (Socket idle = new Socket()) {
            idle.connect(new InetSocketAddress(remote, Runner.SYNC), 2000);
            idle.setSoTimeout(10_000);
            try {
                require(idle.getInputStream().read() == -1, "idle fixture received a byte");
            } catch (SocketException reset) {
                // Both FIN and RST close the synthetic connection before it can exchange data.
            }
            runner.note("idle_tcp_closed");
        }
    }

    private static boolean labAddress(InetAddress address) {
        return address.getHostAddress().matches("10[.]0[.]2[.]1[6-8]");
    }

    /** Bounded transport fixture. Flip at most one byte when armed. */
    private static void passFixtureRecords(Socket from, Socket to, AtomicBoolean arm, AtomicBoolean altered) {
        try {
            DataInputStream input = new DataInputStream(from.getInputStream());
            OutputStream output = to.getOutputStream();
            for (int i = 0; i < 128; i++) {
                byte[] header = new byte[5];
                input.readFully(header);
                int length = ((header[3] & 255) << 8) | (header[4] & 255);
                require(length > 0 && length <= 18_432, "fixture TLS record length");
                byte[] record = new byte[length];
                input.readFully(record);
                if (header[0] == 23 && arm.getAndSet(false)) {
                    record[length - 1] ^= 1;
                    altered.set(true);
                }
                output.write(header);
                output.write(record);
                output.flush();
            }
        } catch (EOFException done) {
            try { to.shutdownOutput(); } catch (IOException ignored) {}
        } catch (IOException closed) {
            // The test requires the receiver's actual SSLException before counting rejection.
        }
    }

    private static final class SocketResult {
        final boolean connected, sameId;
        SocketResult(boolean connected, boolean sameId) { this.connected = connected; this.sameId = sameId; }
    }

    void concurrentBudget() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> verifications = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                verifications.add(pool.submit(() -> {
                    start.await();
                    try {
                        runner.reserveAttempt();
                        return true;
                    } catch (IllegalStateException exhausted) {
                        require("attempt budget before PAKE".equals(exhausted.getMessage()), "budget error");
                        return false;
                    }
                }));
            }
            start.countDown();
            int admitted = 0;
            for (Future<Boolean> check : verifications) if (check.get(5, TimeUnit.SECONDS)) admitted++;
            int expected = Integer.parseInt(runner.option("expected", "5"));
            require(admitted == expected, "durable reservation count " + admitted);
            runner.note("budget_requests=24 admitted=" + admitted + " durable_invite=" +
                runner.store.getInt("windowAttempts", 0) + " durable_global=" + runner.store.getInt("budgetUsed", 0));
        } finally {
            pool.shutdownNow();
        }
    }
}
