package s1a;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.AlgorithmParameters;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

public final class AuditTest {
    static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static void await(CountDownLatch latch) {
        try {
            check(latch.await(5, TimeUnit.SECONDS), "fixture stalled");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    static void gate(ExecutorService pool, boolean blockedWrite) throws Exception {
        SessionFence gate = new SessionFence(pool);
        CountDownLatch abort = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        gate.attach(abort::countDown);
        check(gate.beginWrite(), "initial record");
        if (!blockedWrite) check(gate.beginAck(), "initial ACK");
        try {
            Future<Boolean> worker = pool.submit(() -> {
                await(release);
                return gate.beginAck();
            });
            check(pool.submit(gate::close).get(1, TimeUnit.SECONDS), "close independent of I/O");
            check(abort.await(1, TimeUnit.SECONDS), "transport abort independent of I/O");
            check(!gate.beginWrite() && !gate.beginAck(), "no post-close admissions");
            release.countDown();
            check(!worker.get(1, TimeUnit.SECONDS), "no late ACK after write");
            gate.finishRecord();
            check(!gate.beginWrite(), "worker completion cannot reopen gate");
            check(!gate.close(), "idempotent close");
        } finally {
            release.countDown();
        }
    }

    static final class FakeFence implements DurableFence.Store {
        DurableFence.State state = DurableFence.State.STOPPED;
        boolean fail;
        public DurableFence.State read() { return state; }
        public boolean commit(DurableFence.State next) {
            if (fail) return false;
            state = next;
            return true;
        }
    }

    static void restartFence() {
        for (DurableFence.State target : new DurableFence.State[] {
                DurableFence.State.REVOKED, DurableFence.State.DISABLED}) {
            FakeFence store = new FakeFence();
            DurableFence owner = new DurableFence(store);
            check(owner.armExplicitly(), "persist marker before admitting any connection");
            store.fail = true;
            check(!owner.finish(target), "failed write cannot be reported as durable");
            check(store.state == DurableFence.State.ARMED
                && !new DurableFence(store).armExplicitly(), "crash reopens no listener");
            FakeFence success = new FakeFence();
            DurableFence active = new DurableFence(success);
            check(active.armExplicitly() && active.finish(target), "durable opt-out");
            check(!DurableFence.canStartProbe(success), "no listener after successful opt-out either");
        }
        FakeFence noSpace = new FakeFence();
        noSpace.fail = true;
        check(!new DurableFence(noSpace).armExplicitly(), "no listener without successful preflight");
        noSpace.state = DurableFence.State.UNREADABLE;
        check(!DurableFence.canStartProbe(noSpace), "unreadable store denies network");
    }

    static void budget(ExecutorService pool) throws Exception {
        class Store implements AttemptBudget.Store {
            volatile AttemptBudget.State state = new AttemptBudget.State(9, 0, 0, 0);
            public AttemptBudget.State read() { return state; }
            public boolean commit(AttemptBudget.State next) { state = next; return true; }
        }
        Store store = new Store();
        AttemptBudget budget = new AttemptBudget(store);
        List<Future<Boolean>> contenders = new ArrayList<>();
        for (int i = 0; i < 32; i++) contenders.add(pool.submit(() -> budget.reserve(9, 100)));
        int successes = 0;
        for (Future<Boolean> result : contenders) if (result.get()) successes++;
        check(successes == 5 && store.state.global == 5, "single-process atomic reservations");
        check(!new AttemptBudget(store).reserve(9, 200), "restart retains invitation scope");
        store.state = new AttemptBudget.State(9, 0, 10, 0);
        check(!new AttemptBudget(store).reserve(10, 8), "boot change cannot reset exhaustion");
        check(!new AttemptBudget(store).reserve(10, 8 + 899_999), "full post-boot hold");
        check(new AttemptBudget(store).reserve(10, 8 + 900_000), "window eventually opens");
    }

    static void deadline(ExecutorService pool, ScheduledExecutorService scheduler, boolean handshake) throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        try (ServerSocket server = new ServerSocket(0, 1, loopback);
             Socket raw = new Socket(loopback, server.getLocalPort());
             Socket peer = server.accept()) {
            CountDownLatch done = new CountDownLatch(1);
            Future<?> fixture = pool.submit(() -> {
                try {
                    if (handshake) {
                        await(done);
                    } else {
                        // Each byte arrives well under SO_TIMEOUT but the complete frame never does.
                        peer.getOutputStream().write(new byte[]{0, 0, 0, 64});
                        for (int i = 0; i < 64; i++) {
                            peer.getOutputStream().write(0);
                            peer.getOutputStream().flush();
                            Thread.sleep(90);
                        }
                    }
                } catch (IOException expected) {
                    // Local reader closed its own connection.
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            raw.setSoTimeout(2500);
            long start = System.nanoTime();
            Deadline limit = new Deadline(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()), 500);
            try (Deadline.Registration watchdog = limit.abortAtDeadline(scheduler, raw)) {
                if (handshake) {
                    SSLSocket tls = (SSLSocket) SSLContext.getDefault().getSocketFactory()
                        .createSocket(raw, "127.0.0.1", server.getLocalPort(), false);
                    tls.startHandshake();
                } else {
                    DataInputStream input = new DataInputStream(raw.getInputStream());
                    check(input.readInt() == 64, "fixture header");
                    input.readFully(new byte[64]);
                }
                throw new AssertionError("watchdog should abort incomplete exchange");
            } catch (IOException rejected) {
                long time = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                check(time >= 350 && time < 1900, "watchdog independent of SO_TIMEOUT: " + time);
                System.out.println((handshake ? "TLS" : "slow frame") + " rejected in " + time + " ms");
            } finally {
                done.countDown();
                fixture.cancel(true);
            }
        }
    }

    static void cachedTls(ExecutorService pool, String path) throws Exception {
        char[] password = System.getenv("S1_AUDIT_KEY_PASSWORD").toCharArray();
        java.security.KeyStore identity = java.security.KeyStore.getInstance("PKCS12");
        try (java.io.InputStream input = new java.io.FileInputStream(path)) {
            identity.load(input, password);
        }
        javax.net.ssl.KeyManagerFactory keys = javax.net.ssl.KeyManagerFactory.getInstance(
            javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm());
        keys.init(identity, password);
        java.util.Arrays.fill(password, (char) 0);
        java.security.KeyStore anchors = java.security.KeyStore.getInstance("PKCS12");
        anchors.load(null);
        anchors.setCertificateEntry("fixture", identity.getCertificate("fixture"));
        javax.net.ssl.TrustManagerFactory trust = javax.net.ssl.TrustManagerFactory.getInstance(
            javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        trust.init(anchors);
        SSLContext serverContext = SSLContext.getInstance("TLSv1.2");
        SSLContext clientContext = SSLContext.getInstance("TLSv1.2");
        serverContext.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        clientContext.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        SessionFence gate = new SessionFence(pool);
        try (javax.net.ssl.SSLServerSocket server = (javax.net.ssl.SSLServerSocket)
            serverContext.getServerSocketFactory().createServerSocket(0, 1, loopback)) {
            server.setEnabledProtocols(new String[]{"TLSv1.2"});
            server.setNeedClientAuth(true);
            server.setSoTimeout(2000);
            Future<Boolean> serverResult = pool.submit(() -> {
                byte[] original;
                try (SSLSocket socket = (SSLSocket) server.accept()) {
                    socket.setSoTimeout(2000);
                    socket.startHandshake();
                    original = socket.getSession().getId();
                    check(gate.beginWrite() && gate.beginAck(), "active fixture grant");
                    socket.getOutputStream().write(42);
                    gate.finishRecord();
                }
                gate.close();
                try (SSLSocket socket = (SSLSocket) server.accept()) {
                    socket.setSoTimeout(2000);
                    socket.setEnableSessionCreation(false);
                    socket.startHandshake();
                    check(!gate.beginWrite() && !gate.beginAck(), "resumed TLS must not reopen grant");
                    return java.util.Arrays.equals(original, socket.getSession().getId());
                }
            });
            byte[] original;
            try (SSLSocket socket = (SSLSocket) clientContext.getSocketFactory()
                .createSocket("127.0.0.1", server.getLocalPort())) {
                socket.setSoTimeout(2000);
                socket.setEnabledProtocols(new String[]{"TLSv1.2"});
                socket.startHandshake();
                original = socket.getSession().getId();
                check(socket.getInputStream().read() == 42, "fixture positive control");
            }
            try (SSLSocket socket = (SSLSocket) clientContext.getSocketFactory()
                .createSocket("127.0.0.1", server.getLocalPort())) {
                socket.setSoTimeout(2000);
                socket.setEnabledProtocols(new String[]{"TLSv1.2"});
                socket.setEnableSessionCreation(false);
                socket.startHandshake();
                check(java.util.Arrays.equals(original, socket.getSession().getId()), "real resumed session");
                check(socket.getInputStream().read() == -1, "no record under closed grant");
            }
            check(serverResult.get(3, TimeUnit.SECONDS), "server confirmed cache hit");
            System.out.println("TLS 1.2 real resumption: no data under a closed grant (JVM fixture)");
        }
    }

    static void invitations() throws Exception {
        byte[] synthetic = new byte[32];
        java.util.Arrays.fill(synthetic, (byte) 3);
        AtomicLong clock = new AtomicLong(100);
        try (RamInvitation invite = new RamInvitation(synthetic, clock::get, 50)) {
            check(!invite.authenticateOnce(copy -> false), "failed proof");
            check(invite.authenticateOnce(copy -> java.util.Arrays.equals(copy, synthetic)), "valid proof");
            check(!invite.authenticateOnce(copy -> true), "replay");
        }
        try (RamInvitation invite = new RamInvitation(synthetic, clock::get, 50)) {
            clock.set(150);
            check(!invite.authenticateOnce(copy -> true), "expired at the monotonic boundary");
        }
    }

    static ECParameterSpec curve(String name) throws Exception {
        AlgorithmParameters ec = AlgorithmParameters.getInstance("EC");
        ec.init(new ECGenParameterSpec(name));
        return ec.getParameterSpec(ECParameterSpec.class);
    }

    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();
        try {
            gate(pool, true);
            gate(pool, false);
            restartFence();
            invitations();
            budget(pool);
            AtomicLong clock = new AtomicLong(100);
            Deadline deadline = new Deadline(clock::get, 50);
            clock.set(149);
            check(deadline.remainingMs(1000) == 1, "same absolute budget");
            clock.set(150);
            try {
                deadline.remainingMs(1000);
                throw new AssertionError("deadline must expire on the boundary");
            } catch (SocketTimeoutException expected) { }
            SSLContext.getDefault(); // Warm up the provider outside the timed handshake.
            deadline(pool, watchdog, false);
            deadline(pool, watchdog, true);
            cachedTls(pool, args[0]);
            ECParameterSpec p256 = curve("secp256r1");
            ECParameterSpec wrong = curve("secp256k1");
            check(CertificateProfile.matches(p256, p256.getGenerator(), p256), "P-256");
            check(!CertificateProfile.matches(wrong, wrong.getGenerator(), p256), "other 256-bit curve");
            check(!CertificateProfile.matches(p256, new ECPoint(java.math.BigInteger.ZERO,
                java.math.BigInteger.ZERO), p256), "off-curve point");
            System.out.println("PASS: fenced I/O, fail-closed restart, concurrent PAKE budget, deadlines, P-256");
        } finally {
            pool.shutdownNow();
            watchdog.shutdownNow();
        }
    }
}
