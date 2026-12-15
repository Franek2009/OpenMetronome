package s1a;

import java.io.*;
import java.nio.file.*;

/** Separate JVMs and synthetic persistent stores. No socket or Android framework. */
public final class DecisionTest {
    private static final String A = "a".repeat(64), B = "b".repeat(64);

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        String action = args[1], phase = args[2];
        PendingDecision journal = new PendingDecision(dir.toFile());
        if (phase.equals("close")) {
            Files.writeString(dir.resolve("grants"), A + B);
            journal.prepare(action, action.equals("forget") ? A : null);
            // After transport closure, before any change to the grant store.
            Runtime.getRuntime().halt(41);
        }
        check(journal.pending());
        if (phase.equals("corrupt")) {
            Files.writeString(dir.resolve("screen-control-v1"), "disable" + "0".repeat(32));
            try {
                journal.replay((op,pin) -> { throw new AssertionError(); });
                throw new AssertionError();
            } catch (IOException expected) { check(journal.pending()); }
            return;
        }
        try {
            journal.replay((op,pin) -> {
                check(action.equals(op));
                if (phase.equals("error")) throw new IOException("injected");
                if (op.equals("forget")) {
                    check(A.equals(pin));
                    Path grants = dir.resolve("grants");
                    Files.writeString(grants, Files.readString(grants).replace(pin, ""));
                } else {
                    check(pin == null);
                    Files.writeString(dir.resolve("disabled"), "1");
                }
                if (phase.equals("partial")) Runtime.getRuntime().halt(42);
                Files.writeString(dir.resolve("finished"), op);
            });
        } catch (IOException e) {
            check(phase.equals("error") && journal.pending());
            return;
        }
        check(!journal.pending());
        check(Files.readString(dir.resolve("finished")).equals(action));
        check(Files.readString(dir.resolve("grants")).equals(action.equals("forget") ? B : A+B));
        check(Files.exists(dir.resolve("disabled")) == action.equals("disable"));
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
