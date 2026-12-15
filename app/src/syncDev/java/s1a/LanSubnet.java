package s1a;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/** First field trial: one RFC1918 unicast prefix. Never resolve user input with DNS. */
final class LanSubnet {
    final Inet4Address local;
    final int prefix;
    private final int mask;

    static Inet4Address literal(String value) {
        if (value.length() > 15) throw new IllegalArgumentException();
        String[] parts = value.split("[.]", -1);
        if (parts.length != 4) throw new IllegalArgumentException();
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) throw new IllegalArgumentException();
            int octet = Integer.parseInt(parts[i]);
            if (octet > 255) throw new IllegalArgumentException();
            bytes[i] = (byte) octet;
        }
        try {
            Inet4Address address = (Inet4Address) InetAddress.getByAddress(bytes);
            if (!address.isSiteLocalAddress()) throw new IllegalArgumentException();
            return address;
        } catch (UnknownHostException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static int bits(InetAddress address) {
        return java.nio.ByteBuffer.wrap(address.getAddress()).getInt();
    }

    LanSubnet(Inet4Address local, int prefix) {
        int first = local.getAddress()[0] & 255;
        if (!local.isSiteLocalAddress() || prefix < (first == 10 ? 8 : first == 172 ? 12 : 16)
                || prefix > 30) throw new IllegalArgumentException();
        this.local = local;
        this.prefix = prefix;
        this.mask = -1 << (32 - prefix);
        if (!unicast(local)) throw new IllegalArgumentException();
    }

    private boolean unicast(InetAddress candidate) {
        int host = bits(candidate) & ~mask;
        return host != 0 && host != ~mask;
    }

    boolean accepts(InetAddress candidate) {
        return candidate instanceof Inet4Address && !candidate.equals(local) &&
            ((bits(local) ^ bits(candidate)) & mask) == 0 && unicast(candidate);
    }
}
