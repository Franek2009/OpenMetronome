package s1a;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Covers listener, accepted TCP, and dialling TCP before TLS exists. */
final class ConnectionScope implements Closeable {
    private final Set<Closeable> open = new HashSet<>();
    private boolean closed, admitted;

    <T extends Closeable> T track(T socket) throws IOException {
        synchronized (this) {
            if (!closed) {
                open.add(socket);
                return socket;
            }
        }
        socket.close();
        throw new IOException("connection scope closed");
    }

    synchronized void admit() throws IOException {
        if (closed || admitted) throw new IOException("connection admission closed");
        admitted = true;
    }

    synchronized void forget(Closeable socket) { open.remove(socket); }

    synchronized void requireOpen() throws IOException {
        if (closed) throw new IOException("connection scope closed");
    }

    @Override public void close() {
        ArrayList<Closeable> sockets;
        synchronized (this) {
            closed = true;
            sockets = new ArrayList<>(open);
            open.clear();
        }
        for (Closeable socket : sockets) {
            try { socket.close(); } catch (IOException ignored) { /* Close remaining sockets. */ }
        }
    }
}
