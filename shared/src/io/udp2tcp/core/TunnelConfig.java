package io.udp2tcp.core;

/**
 * Immutable configuration for one tunnel endpoint.
 *
 * <p>In SERVER mode {@code bindHost:bindPort} is the TCP listener and
 * {@code targetHost:targetPort} is the fixed UDP service that received
 * datagrams are forwarded to. In CLIENT mode {@code bindHost:bindPort} is the
 * local UDP listener and {@code peerHost:peerPort} is the remote TCP server.</p>
 */
public final class TunnelConfig {
    public static final int DEFAULT_TCP_PORT = 9000;
    public static final int DEFAULT_UDP_PORT = 19132;
    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 20_000;
    public static final int DEFAULT_SESSION_IDLE_MS = 120_000;
    public static final int DEFAULT_MAX_SESSIONS = 256;

    private final TunnelMode mode;
    private final String bindHost;
    private final int bindPort;
    private final String peerHost;
    private final int peerPort;
    private final String targetHost;
    private final int targetPort;
    private final String secret;
    private final int connectTimeoutMs;
    private final int sessionIdleMs;
    private final int maxSessions;
    private final TunnelTransport transport;
    private final String wssPath;
    private final boolean p2pUdp;
    private final boolean p2pTcp;

    public TunnelConfig(TunnelMode mode,
                        String bindHost, int bindPort,
                        String peerHost, int peerPort,
                        String targetHost, int targetPort,
                        String secret,
                        int connectTimeoutMs,
                        int sessionIdleMs,
                        int maxSessions) {
        this(mode, bindHost, bindPort, peerHost, peerPort, targetHost, targetPort, secret,
                connectTimeoutMs, sessionIdleMs, maxSessions, TunnelTransport.TCP, "/tunnel", false, false);
    }

    public TunnelConfig(TunnelMode mode,
                        String bindHost, int bindPort,
                        String peerHost, int peerPort,
                        String targetHost, int targetPort,
                        String secret,
                        int connectTimeoutMs,
                        int sessionIdleMs,
                        int maxSessions,
                        TunnelTransport transport,
                        String wssPath) {
        this(mode, bindHost, bindPort, peerHost, peerPort, targetHost, targetPort, secret,
                connectTimeoutMs, sessionIdleMs, maxSessions, transport, wssPath, false, false);
    }

    public TunnelConfig(TunnelMode mode,
                        String bindHost, int bindPort,
                        String peerHost, int peerPort,
                        String targetHost, int targetPort,
                        String secret,
                        int connectTimeoutMs,
                        int sessionIdleMs,
                        int maxSessions,
                        TunnelTransport transport,
                        String wssPath,
                        boolean p2pUdp,
                        boolean p2pTcp) {
        if (mode == null) {
            throw new IllegalArgumentException("模式不能为空");
        }
        this.mode = mode;

        String bind = clean(bindHost);
        if (bind.isEmpty()) {
            bind = mode == TunnelMode.SERVER ? "0.0.0.0" : "127.0.0.1";
        }
        this.bindHost = bind;
        this.bindPort = requirePort(bindPort, "本地端口");

        this.peerHost = clean(peerHost);
        this.peerPort = mode == TunnelMode.CLIENT ? requirePort(peerPort, "服务器端口") : 0;
        if (mode == TunnelMode.CLIENT && this.peerHost.isEmpty()) {
            throw new IllegalArgumentException("服务器地址不能为空");
        }

        this.targetHost = clean(targetHost);
        this.targetPort = mode == TunnelMode.SERVER ? requirePort(targetPort, "目标 UDP 端口") : 0;
        if (mode == TunnelMode.SERVER && this.targetHost.isEmpty()) {
            throw new IllegalArgumentException("目标 UDP 地址不能为空");
        }

        this.secret = secret == null ? "" : secret;
        this.connectTimeoutMs = clamp(connectTimeoutMs, 1000, 60_000, DEFAULT_CONNECT_TIMEOUT_MS);
        this.sessionIdleMs = clamp(sessionIdleMs, 10_000, 3_600_000, DEFAULT_SESSION_IDLE_MS);
        this.maxSessions = clamp(maxSessions, 1, 4096, DEFAULT_MAX_SESSIONS);
        this.transport = transport == null ? TunnelTransport.TCP : transport;
        String path = clean(wssPath);
        if (path.isEmpty()) {
            path = "/tunnel";
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        this.wssPath = path;
        this.p2pUdp = p2pUdp;
        this.p2pTcp = p2pTcp;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static int requirePort(int port, String label) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(label + "必须在 1 - 65535 之间");
        }
        return port;
    }

    private static int clamp(int value, int min, int max, int fallback) {
        if (value == 0) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    public TunnelMode mode() { return mode; }
    public String bindHost() { return bindHost; }
    public int bindPort() { return bindPort; }
    public String peerHost() { return peerHost; }
    public int peerPort() { return peerPort; }
    public String targetHost() { return targetHost; }
    public int targetPort() { return targetPort; }
    public String secret() { return secret; }
    public boolean encrypted() { return !secret.isEmpty(); }
    public int connectTimeoutMs() { return connectTimeoutMs; }
    public int sessionIdleMs() { return sessionIdleMs; }
    public int maxSessions() { return maxSessions; }
    public TunnelTransport transport() { return transport; }
    public String wssPath() { return wssPath; }
    public boolean p2pUdp() { return p2pUdp; }
    public boolean p2pTcp() { return p2pTcp; }

    public String localEndpoint() {
        return bindHost + ":" + bindPort;
    }

    public String peerEndpoint() {
        return mode == TunnelMode.CLIENT ? peerHost + ":" + peerPort : targetHost + ":" + targetPort;
    }

    public static TunnelConfig server(String bindHost, int bindPort, String targetHost, int targetPort, String secret) {
        return new TunnelConfig(TunnelMode.SERVER, bindHost, bindPort, "", 0, targetHost, targetPort,
                secret, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_SESSION_IDLE_MS, DEFAULT_MAX_SESSIONS);
    }

    public static TunnelConfig client(String bindHost, int bindPort, String peerHost, int peerPort, String secret) {
        return new TunnelConfig(TunnelMode.CLIENT, bindHost, bindPort, peerHost, peerPort, "", 0,
                secret, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_SESSION_IDLE_MS, DEFAULT_MAX_SESSIONS,
                TunnelTransport.TCP, "/tunnel");
    }

    public static TunnelConfig clientWss(String bindHost, int bindPort, String peerHost, int peerPort,
                                         String secret, String path) {
        return new TunnelConfig(TunnelMode.CLIENT, bindHost, bindPort, peerHost, peerPort, "", 0,
                secret, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_SESSION_IDLE_MS, DEFAULT_MAX_SESSIONS,
                TunnelTransport.WSS, path);
    }
}
