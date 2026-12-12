package s1a;

import java.util.Arrays;
import java.util.function.LongSupplier;

/** Testable lifetime contract for the proposed in-process QR invitation. */
final class RamInvitation implements AutoCloseable {
    private final LongSupplier clock;
    private final long expires;
    private byte[] secret;

    RamInvitation(byte[] secret, LongSupplier clock, long durationMs) {
        if (secret.length != 32 || durationMs <= 0) throw new IllegalArgumentException("invitation");
        this.secret = secret.clone();
        this.clock = clock;
        this.expires = Math.addExact(clock.getAsLong(), durationMs);
    }

    interface Use {
        boolean authenticate(byte[] copy) throws Exception;
    }

    synchronized boolean authenticateOnce(Use use) throws Exception {
        if (clock.getAsLong() >= expires) close();
        if (secret == null) return false;
        byte[] copy = secret.clone();
        try {
            if (!use.authenticate(copy)) return false;
            close();
            return true;
        } finally {
            Arrays.fill(copy, (byte) 0);
        }
    }

    public synchronized void close() {
        if (secret != null) Arrays.fill(secret, (byte) 0);
        secret = null;
    }
}
