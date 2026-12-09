package io.udp2tcp.core;

public final class TunnelStats {
    public static final TunnelStats EMPTY = new TunnelStats(0, 0, 0, 0, 0, 0, 0, 0, false, 0);

    public final long bytesUp;
    public final long bytesDown;
    public final long packetsUp;
    public final long packetsDown;
    public final int sessions;
    public final int udpSessions;
    public final int tcpSessions;
    public final int clients;
    public final boolean peerConnected;
    public final long uptimeMs;

    public TunnelStats(long bytesUp, long bytesDown, long packetsUp, long packetsDown,
                       int sessions, int udpSessions, int tcpSessions,
                       int clients, boolean peerConnected, long uptimeMs) {
        this.bytesUp = bytesUp;
        this.bytesDown = bytesDown;
        this.packetsUp = packetsUp;
        this.packetsDown = packetsDown;
        this.sessions = sessions;
        this.udpSessions = udpSessions;
        this.tcpSessions = tcpSessions;
        this.clients = clients;
        this.peerConnected = peerConnected;
        this.uptimeMs = uptimeMs;
    }
}
