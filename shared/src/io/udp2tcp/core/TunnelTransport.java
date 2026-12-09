package io.udp2tcp.core;

public enum TunnelTransport {
    TCP("普通 TCP"),
    WS("WebSocket"),
    WSS("Cloudflare WSS");

    private final String label;

    TunnelTransport(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
