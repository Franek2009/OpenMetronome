package s1a;

import android.content.SharedPreferences;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import static s1a.Runner.require;

/** The process owner serializes promotion and expiry of the single incomplete grant. */
final class PreparedPairing {
    private static final String BOOT = "preparedBoot", UNTIL = "preparedUntil";
    static final long LIFETIME_MS = 120_000L;
    private final SharedPreferences store;
    private final LongSupplier boot, now;
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> timer;

    PreparedPairing(SharedPreferences store, LongSupplier boot, LongSupplier now, ScheduledExecutorService scheduler) {
        this.store = store;
        this.boot = boot;
        this.now = now;
        this.scheduler = scheduler;
    }

    synchronized boolean recover() {
        if (!"PREPARED".equals(store.getString("state", ""))) return false;
        long time = now.getAsLong(), currentBoot = boot.getAsLong();
        long remaining = store.getLong(UNTIL, -1) - time;
        if (currentBoot >= 0 && currentBoot == store.getLong(BOOT, -1) && remaining > 0 && remaining <= LIFETIME_MS) {
            schedule(remaining);
            return false;
        }
        cancel();
        require(store.edit().remove("state").remove("pin").remove("sid").remove("hash").remove("role")
            .remove(BOOT).remove(UNTIL).commit(), "expired pairing cleanup not durable");
        return true;
    }

    synchronized void prepare(String pin, String sid, String hash, int role, long lifetime) {
        long currentBoot = boot.getAsLong();
        require(currentBoot >= 0 && lifetime > 0 && lifetime <= LIFETIME_MS, "prepared expiry clock");
        require(store.edit().putString("state", "PREPARED").putString("pin", pin).putString("sid", sid)
            .putString("hash", hash).putInt("role", role).putLong(BOOT, currentBoot)
            .putLong(UNTIL, Math.addExact(now.getAsLong(), lifetime)).commit(), "prepare failed");
        schedule(lifetime);
    }

    synchronized void activate(String expectedSid) {
        recover();
        require("PREPARED".equals(store.getString("state", "")) && expectedSid.equals(store.getString("sid", "")),
            "no prepared grant for this session");
        require(store.edit().putString("state", "ACTIVE").remove(BOOT).remove(UNTIL).commit(), "active failed");
        cancel();
    }

    private void schedule(long delay) {
        cancel();
        timer = scheduler.schedule(this::recover, delay, TimeUnit.MILLISECONDS);
    }

    private void cancel() {
        if (timer != null) timer.cancel(false);
        timer = null;
    }
}
