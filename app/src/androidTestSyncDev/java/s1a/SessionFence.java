package s1a;

import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Admission decisions are separate from transport shutdown and durable I/O. */
final class SessionFence {
    static final int IDLE = 0, WRITING = 1, ACKING = 2, CLOSED = 3;
    private final AtomicInteger phase = new AtomicInteger(IDLE);
    private final AtomicReference<Runnable> transport = new AtomicReference<>();
    private final Executor closer;

    SessionFence(Executor closer) {
        this.closer = closer;
    }

    void attach(Runnable abort) throws IOException {
        if (!transport.compareAndSet(null, abort))
            throw new IllegalStateException("transport already attached");
        if (phase.get() == CLOSED) {
            detach();
            throw new IOException("authorization already closed");
        }
    }

    boolean close() {
        if (phase.getAndSet(CLOSED) == CLOSED) return false;
        detach();
        return true;
    }

    private void detach() {
        Runnable abort = transport.getAndSet(null);
        if (abort != null) closer.execute(abort);
    }

    void requireOpen() throws IOException {
        if (phase.get() == CLOSED) throw new IOException("authorization already closed");
    }

    boolean beginWrite() {
        return phase.compareAndSet(IDLE, WRITING);
    }

    boolean beginAck() {
        return phase.compareAndSet(WRITING, ACKING);
    }

    void finishRecord() {
        phase.compareAndSet(ACKING, IDLE);
        phase.compareAndSet(WRITING, IDLE);
    }
}
