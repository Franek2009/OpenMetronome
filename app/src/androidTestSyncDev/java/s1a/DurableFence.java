package s1a;

/** A previously armed process may have failed to record why it stopped. */
final class DurableFence {
    enum State { STOPPED, ARMED, DISABLED, REVOKED, UNREADABLE }

    interface Store {
        State read();
        boolean commit(State state);
    }

    private final Store store;
    private boolean armed;

    DurableFence(Store store) {
        this.store = store;
    }

    synchronized boolean armExplicitly() {
        if (armed || store.read() != State.STOPPED) return false;
        if (!store.commit(State.ARMED)) return false;
        armed = true;
        return true;
    }

    synchronized boolean finish(State target) {
        if (!armed || (target != State.STOPPED && target != State.DISABLED && target != State.REVOKED))
            return false;
        armed = false;
        return store.commit(target);
    }

    static boolean canStartProbe(Store store) {
        return store.read() == State.STOPPED;
    }
}
