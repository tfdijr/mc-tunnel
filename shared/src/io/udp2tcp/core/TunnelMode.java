package io.udp2tcp.core;

public enum TunnelMode {
    SERVER("服务端"),
    CLIENT("客户端");

    private final String label;

    TunnelMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
