package s1a;

final class AttemptBudget {
    static final long GLOBAL_WINDOW_MS = 900_000;
    static final int GLOBAL_LIMIT = 10, INVITE_LIMIT = 5;

    static final class State {
        final long boot, start;
        final int global, invite;

        State(long boot, long start, int global, int invite) {
            this.boot = boot;
            this.start = start;
            this.global = global;
            this.invite = invite;
        }
    }

    interface Store {
        State read();
        boolean commit(State next);
    }

    private final Store store;
    AttemptBudget(Store store) { this.store = store; }

    /** Single process owner. No expensive work may start without a durable reservation. */
    synchronized boolean reserve(long boot, long now) {
        State previous = store.read();
        if (boot < 0 || now < 0 || previous == null) return false;
        int global = previous.global;
        long start = previous.start;
        if (previous.boot != boot || now < start) {
            // Hold the previous usage for a full window from the new monotonic origin.
            start = now;
            if (!store.commit(new State(boot, start, global, previous.invite))) return false;
        } else if (now - start >= GLOBAL_WINDOW_MS) {
            start = now;
            global = 0;
        }
        if (global >= GLOBAL_LIMIT || previous.invite >= INVITE_LIMIT) return false;
        return store.commit(new State(boot, start, global + 1, previous.invite + 1));
    }
}
