package s1a;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** Single administrative intent. A torn marker is a refusal, never an implicit enable. */
final class PendingDecision {
    private final File file;
    PendingDecision(File root) { file = new File(root, "screen-control-v1"); }

    interface Apply { void run(String action, String pin) throws IOException; }

    private static byte[] hash(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static boolean valid(String text) {
        return text.equals("disable") || text.matches("forget:[0-9a-f]{64}");
    }

    void prepare(String action, String pin) throws IOException {
        String text = action.equals("forget") ? "forget:" + pin : action;
        if (!valid(text) || !file.createNewFile()) throw new IOException("control not prepared");
        byte[] body = text.getBytes(StandardCharsets.US_ASCII);
        try (FileOutputStream stream = new FileOutputStream(file)) {
            stream.write(body);
            stream.write(hash(body));
            stream.getFD().sync();
        }
    }

    boolean pending() { return !Files.notExists(file.toPath()); }

    void replay(Apply apply) throws IOException {
        long size = file.length();
        if (size != 39 && size != 103) throw new IOException("invalid control length");
        byte[] body = new byte[(int)size - 32];
        byte[] digest = new byte[32];
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            input.readFully(body);
            input.readFully(digest);
            if (input.read() != -1 || !Arrays.equals(hash(body), digest))
                throw new IOException("invalid control checksum");
        }
        String text = new String(body, StandardCharsets.US_ASCII);
        if (!valid(text)) throw new IOException("invalid control");
        if (text.equals("disable")) apply.run("disable", null);
        else apply.run("forget", text.substring(7));
        // Callback returns only after BOTH the grant store and fence have committed.
        Files.delete(file.toPath());
    }
}
