package io.udp2tcp.core;

public interface TunnelListener {
    void onStateChanged(TunnelState state, String message);

    void onLog(LogLevel level, String message);
}
