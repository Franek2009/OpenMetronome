package s1a;

import java.io.Closeable;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

final class Deadline {
    private final LongSupplier clock;
    private final long end;

    Deadline(LongSupplier clock, long durationMs) {
        this.clock = clock;
        this.end = Math.addExact(clock.getAsLong(), durationMs);
    }

    int remainingMs(int maximum) throws SocketTimeoutException {
        long left = end - clock.getAsLong();
        if (left <= 0) throw new SocketTimeoutException("absolute deadline");
        return (int) Math.min(maximum, left);
    }

    Registration abortAtDeadline(ScheduledExecutorService scheduler, Closeable socket) throws IOException {
        int left = remainingMs(Integer.MAX_VALUE);
        return new Registration(scheduler.schedule(() -> {
            try { socket.close(); } catch (IOException ignored) { }
        }, left, TimeUnit.MILLISECONDS));
    }

    static final class Registration implements AutoCloseable {
        private final ScheduledFuture<?> watchdog;
        Registration(ScheduledFuture<?> watchdog) { this.watchdog = watchdog; }
        public void close() { watchdog.cancel(false); }
    }
}
