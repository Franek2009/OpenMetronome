package s1a;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Keeps the budget and pairing stores under one verified Android process owner. */
final class ProbeOwner implements Closeable {
    private static final AtomicBoolean ACQUIRED = new AtomicBoolean();
    private final RandomAccessFile file;
    private final FileLock lock;

    private ProbeOwner(RandomAccessFile file, FileLock lock) {
        this.file = file;
        this.lock = lock;
    }

    static ProbeOwner acquire(Context context) throws IOException {
        String process;
        if (Build.VERSION.SDK_INT >= 28) {
            process = Application.getProcessName();
        } else {
            byte[] name = new byte[256];
            try (FileInputStream input = new FileInputStream("/proc/self/cmdline")) {
                int count = input.read(name), end = 0;
                while (end < count && name[end] != 0) end++;
                process = new String(name, 0, end, StandardCharsets.UTF_8);
            }
        }
        if (!context.getPackageName().equals(process)) throw new IOException("unexpected pairing owner process");
        if (!ACQUIRED.compareAndSet(false, true)) throw new IOException("pairing owner already active");
        boolean owned = false;
        try {
            RandomAccessFile file = new RandomAccessFile(new File(context.getFilesDir(), "pairing-owner.lock"), "rw");
            try {
                FileLock lock = file.getChannel().tryLock();
                if (lock == null) throw new IOException("pairing owner already active");
                owned = true;
                return new ProbeOwner(file, lock);
            } catch (IOException | OverlappingFileLockException failure) {
                try { file.close(); } catch (IOException closeFailure) { failure.addSuppressed(closeFailure); }
                throw new IOException("cannot establish pairing owner", failure);
            }
        } finally {
            if (!owned) ACQUIRED.set(false);
        }
    }

    @Override public void close() throws IOException {
        try { lock.release(); } finally {
            try { file.close(); } finally { ACQUIRED.set(false); }
        }
    }
}
