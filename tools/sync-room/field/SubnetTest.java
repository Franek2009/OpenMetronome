package s1a;

public final class SubnetTest {
    private static void reject(Runnable block) {
        try { block.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("accepted invalid input");
    }

    public static void main(String[] args) {
        for (String invalid : new String[]{"localhost", "127.0.0.1", "10.1", "10.0.0.01", "::1",
                "10.0.0.256", "224.0.0.251", "0.0.0.0", "172.32.0.2", "8.8.8.8", "192.168.1.1:80"})
            reject(() -> LanSubnet.literal(invalid));
        LanSubnet lan = new LanSubnet(LanSubnet.literal("192.168.23.135"), 25);
        for (String invalid : new String[]{"192.168.23.135", "192.168.23.128", "192.168.23.255",
                "192.168.23.2", "192.168.24.155", "10.0.2.16"})
            if (lan.accepts(LanSubnet.literal(invalid))) throw new AssertionError();
        if (!lan.accepts(LanSubnet.literal("192.168.23.254"))) throw new AssertionError();
        reject(() -> new LanSubnet(lan.local, 15));
        reject(() -> new LanSubnet(lan.local, 31));
        reject(() -> new LanSubnet(LanSubnet.literal("10.0.0.0"), 24));
        for (String local : new String[]{"10.0.2.16", "172.16.0.45", "192.168.10.99"}) {
            LanSubnet subnet = new LanSubnet(LanSubnet.literal(local), 24);
            if (!subnet.accepts(LanSubnet.literal(local.substring(0, local.lastIndexOf('.') + 1) + "77")))
                throw new AssertionError();
        }
        System.out.println("PASS subnet");
    }
}
