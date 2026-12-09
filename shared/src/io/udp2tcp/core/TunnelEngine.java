package io.udp2tcp.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A bidirectional UDP-over-TCP tunnel.
 *
 * <p>Server mode listens for tunnel clients over TCP and forwards every framed
 * datagram to a fixed UDP target. Client mode listens for local UDP datagrams
 * and multiplexes all local peers over one TCP connection to the server.</p>
 */
public final class TunnelEngine {
    private static final int MAX_CLIENTS = 64;
    private static final long PING_INTERVAL_NS = TimeUnit.SECONDS.toNanos(15);
    private static final long HEARTBEAT_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(45);
    private static final byte[] EMPTY = new byte[0];

    private final TunnelConfig config;
    private final TunnelListener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong bytesUp = new AtomicLong();
    private final AtomicLong bytesDown = new AtomicLong();
    private final AtomicLong packetsUp = new AtomicLong();
    private final AtomicLong packetsDown = new AtomicLong();

    private volatile TunnelState state = TunnelState.IDLE;
    private volatile String stateMessage = "未启动";
    private volatile long startedAt;
    private volatile Runtime runtime;
    private ScheduledExecutorService scheduler;

    public TunnelEngine(TunnelConfig config, TunnelListener listener) {
        if (config == null) {
            throw new IllegalArgumentException("配置不能为空");
        }
        this.config = config;
        this.listener = listener;
    }

    public TunnelConfig config() {
        return config;
    }

    public TunnelState state() {
        return state;
    }

    public String stateMessage() {
        return stateMessage;
    }

    public boolean isRunning() {
        return running.get();
    }

    public synchronized void start() throws TunnelException {
        if (running.get()) {
            return;
        }
        bytesUp.set(0);
        bytesDown.set(0);
        packetsUp.set(0);
        packetsDown.set(0);
        startedAt = System.currentTimeMillis();
        setState(TunnelState.STARTING, "正在启动 " + config.mode().label() + "…");
        running.set(true);

        scheduler = Executors.newSingleThreadScheduledExecutor(new NamedThreadFactory("udp2tcp-housekeeping"));
        try {
            Runtime next = config.mode() == TunnelMode.SERVER ? new ServerRuntime() : new ClientRuntime();
            runtime = next;
            next.start();
            scheduler.scheduleWithFixedDelay(new Runnable() {
                @Override
                public void run() {
                    Runtime active = runtime;
                    if (active != null && running.get()) {
                        try {
                            active.housekeep();
                        } catch (Throwable t) {
                            log(LogLevel.WARN, "会话清理失败: " + safeMessage(t));
                        }
                    }
                }
            }, 10, 10, TimeUnit.SECONDS);
        } catch (Exception e) {
            running.set(false);
            Runtime failed = runtime;
            runtime = null;
            if (failed != null) {
                failed.stop();
            }
            scheduler.shutdownNow();
            setState(TunnelState.ERROR, friendlyError(e));
            log(LogLevel.ERROR, friendlyError(e));
            throw new TunnelException(friendlyError(e), e);
        }
    }

    public synchronized void stop() {
        if (!running.getAndSet(false)) {
            setState(TunnelState.IDLE, "已停止");
            return;
        }
        setState(TunnelState.STOPPING, "正在停止…");
        ScheduledExecutorService s = scheduler;
        scheduler = null;
        if (s != null) {
            s.shutdownNow();
        }
        Runtime current = runtime;
        runtime = null;
        if (current != null) {
            current.stop();
        }
        setState(TunnelState.IDLE, "已停止");
    }

    public TunnelStats snapshot() {
        Runtime current = runtime;
        int sessions = current == null ? 0 : current.sessionCount();
        int udpSessions = current == null ? 0 : current.udpSessionCount();
        int tcpSessions = current == null ? 0 : current.tcpSessionCount();
        int clients = current == null ? 0 : current.clientCount();
        boolean connected = current != null && current.peerConnected();
        long uptime = running.get() ? Math.max(0, System.currentTimeMillis() - startedAt) : 0;
        return new TunnelStats(bytesUp.get(), bytesDown.get(), packetsUp.get(), packetsDown.get(),
                sessions, udpSessions, tcpSessions, clients, connected, uptime);
    }

    void addUp(int bytes) {
        bytesUp.addAndGet(bytes);
        packetsUp.incrementAndGet();
    }

    void addDown(int bytes) {
        bytesDown.addAndGet(bytes);
        packetsDown.incrementAndGet();
    }

    void log(LogLevel level, String message) {
        TunnelListener l = listener;
        if (l != null) {
            try {
                l.onLog(level, message);
            } catch (Throwable ignored) {
                // Listener failures must never stop the tunnel.
            }
        }
    }

    void setState(TunnelState next, String message) {
        if (state == next && stateMessage.equals(message)) {
            return;
        }
        state = next;
        stateMessage = message;
        TunnelListener l = listener;
        if (l != null) {
            try {
                l.onStateChanged(next, message);
            } catch (Throwable ignored) {
                // Listener failures must never stop the tunnel.
            }
        }
    }

    private static String friendlyError(Throwable error) {
        String message = safeMessage(error);
        if (message.contains("Address already in use") || message.contains("绑定")) {
            return "端口已被占用，请更换端口或关闭占用程序";
        }
        if (message.contains("UnknownHost") || message.contains("未知主机")) {
            return "无法解析地址，请检查主机名";
        }
        if (message.contains("认证失败") || message.contains("解密")) {
            return message;
        }
        return message;
    }

    private static String safeMessage(Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? error.getClass().getSimpleName() : message;
    }

    private interface Runtime {
        void start() throws Exception;
        void stop();
        void housekeep();
        int sessionCount();
        int udpSessionCount();
        int tcpSessionCount();
        int clientCount();
        boolean peerConnected();
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final String prefix;
        private final AtomicInteger counter = new AtomicInteger();

        NamedThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }

    private static Thread thread(String name, Runnable runnable) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    private static void join(Thread thread, long millis) {
        if (thread == null || thread == Thread.currentThread()) {
            return;
        }
        try {
            thread.join(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class Outbound {
        final byte type;
        final int session;
        final byte[] payload;

        Outbound(byte type, int session, byte[] payload) {
            this.type = type;
            this.session = session;
            this.payload = payload;
        }
    }

    private final class ClientRuntime implements Runtime {
        private final DatagramSocket udp;
        private final ServerSocket tcpServer;
        private final Object channelLock = new Object();
        private final BlockingQueue<Outbound> queue = new LinkedBlockingQueue<Outbound>(2048);
        private final Map<InetSocketAddress, ClientSession> bySource =
                new ConcurrentHashMap<InetSocketAddress, ClientSession>();
        private final Map<Integer, ClientSession> byId = new ConcurrentHashMap<Integer, ClientSession>();
        private final Map<Integer, LocalTcpSession> tcpSessions =
                new ConcurrentHashMap<Integer, LocalTcpSession>();
        private final AtomicInteger nextSession = new AtomicInteger(1);
        private final AtomicInteger nextTcpSession = new AtomicInteger(1);
        private volatile SecureChannel channel;
        private volatile Transport tcpTransport;
        private volatile P2PManager p2p;
        private volatile boolean active;
        private Thread worker;
        private Thread reader;
        private Thread tcpAcceptor;
        private volatile long lastReceived;
        private volatile long lastPing;
        private volatile long lastQueueWarning;

        ClientRuntime() throws IOException {
            DatagramSocket socket = new DatagramSocket(null);
            try {
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(InetAddress.getByName(config.bindHost()), config.bindPort()));
                try {
                    socket.setReceiveBufferSize(1024 * 1024);
                } catch (SocketException ignored) {
                    // Keep the platform default.
                }
                ServerSocket server = new ServerSocket();
                try {
                    server.setReuseAddress(true);
                    server.bind(new InetSocketAddress(InetAddress.getByName(config.bindHost()), config.bindPort()), 50);
                } catch (IOException e) {
                    try {
                        server.close();
                    } catch (IOException ignored) {
                        // best effort
                    }
                    throw e;
                }
                this.tcpServer = server;
            } catch (IOException e) {
                socket.close();
                throw e;
            }
            this.udp = socket;
        }

        @Override
        public void start() {
            active = true;
            log(LogLevel.INFO, "本地 UDP/TCP 监听 " + config.localEndpoint()
                    + (config.encrypted() ? " · 已启用加密" : " · 未加密"));
            log(LogLevel.INFO, "远程服务器 " + config.peerHost() + ":" + config.peerPort()
                    + " · " + config.transport().label());
            setState(TunnelState.WAITING, "正在连接服务器 " + config.peerHost() + ":" + config.peerPort());
            worker = thread("udp2tcp-client-writer", new Runnable() {
                @Override
                public void run() {
                    writerLoop();
                }
            });
            worker.start();
            tcpAcceptor = thread("udp2tcp-client-tcp", new Runnable() {
                @Override
                public void run() {
                    tcpAcceptLoop();
                }
            });
            tcpAcceptor.start();
            Thread udpThread = thread("udp2tcp-client-udp", new Runnable() {
                @Override
                public void run() {
                    udpLoop();
                }
            });
            udpThread.start();
        }

        private void writerLoop() {
            long backoff = 700;
            while (active) {
                try {
                    if (channel == null) {
                        try {
                            connect();
                            backoff = 700;
                        } catch (IOException e) {
                            if (!active) {
                                break;
                            }
                            clearSessions();
                            setState(TunnelState.WAITING, "无法连接服务器，" + (backoff / 1000)
                                    + " 秒后重试 · " + safeMessage(e));
                            log(LogLevel.WARN, "连接服务器失败: " + safeMessage(e));
                            sleepQuietly(backoff);
                            backoff = Math.min(5000, backoff * 2);
                            continue;
                        }
                    }

                    Outbound outbound = queue.poll(250, TimeUnit.MILLISECONDS);
                    if (outbound != null) {
                        SecureChannel current = channel;
                        if (current != null) {
                            current.sendFrame(outbound.type, outbound.session, outbound.payload);
                            if (outbound.type == Frame.DATA) {
                                addUp(outbound.payload.length);
                            }
                        }
                    }

                    long now = System.nanoTime();
                    SecureChannel current = channel;
                    if (current != null) {
                        if (now - lastReceived > HEARTBEAT_TIMEOUT_NS) {
                            log(LogLevel.WARN, "隧道心跳超时，准备重连");
                            dropConnection("心跳超时");
                            continue;
                        }
                        if (now - lastPing > PING_INTERVAL_NS) {
                            current.sendFrame(Frame.PING, 0, EMPTY);
                            lastPing = now;
                        }
                    }
                    expireSessions(now);
                } catch (InterruptedException e) {
                    break;
                } catch (IOException e) {
                    if (active) {
                        log(LogLevel.WARN, "隧道连接中断: " + safeMessage(e));
                        dropConnection("连接中断");
                    }
                } catch (Throwable t) {
                    if (active) {
                        log(LogLevel.ERROR, "客户端异常: " + safeMessage(t));
                        dropConnection("客户端异常");
                        sleepQuietly(1000);
                    }
                }
            }
        }

        private void connect() throws IOException {
            Transport transport = null;
            try {
                if (config.transport() == TunnelTransport.WSS
                        || config.transport() == TunnelTransport.WS) {
                    transport = WebSocketTransport.connect(config.peerHost(), config.peerPort(),
                            config.wssPath(), config.transport() == TunnelTransport.WSS,
                            config.connectTimeoutMs());
                } else {
                    transport = SocketTransport.connectPlain(config.peerHost(), config.peerPort(),
                            config.connectTimeoutMs());
                }
                transport.setSoTimeout(Math.max(15_000, config.connectTimeoutMs()));
                SecureChannel next = SecureChannel.connectClient(transport, config.secret());
                transport.setSoTimeout(0);
                synchronized (channelLock) {
                    if (!active) {
                        next.close();
                        throw new IOException("已停止");
                    }
                    tcpTransport = transport;
                    channel = next;
                    lastReceived = System.nanoTime();
                    lastPing = lastReceived;
                }
                reader = thread("udp2tcp-client-reader", new Runnable() {
                    @Override
                    public void run() {
                        readLoop(next);
                    }
                });
                reader.start();
                startP2P(next);
                setState(TunnelState.CONNECTED, "隧道已连接 · " + config.peerHost() + ":" + config.peerPort()
                        + " · " + config.transport().label());
                log(LogLevel.SUCCESS, "已连接服务器 " + config.peerHost() + ":" + config.peerPort()
                        + "（" + config.transport().label() + "）"
                        + (next.isEncrypted() ? " · AES-256-GCM 加密" : " · 未加密"));
            } catch (IOException e) {
                if (transport != null) {
                    transport.close();
                }
                throw e;
            }
        }

        private void startP2P(final SecureChannel source) {
            if (!config.p2pUdp() && !config.p2pTcp()) {
                return;
            }
            P2PManager manager = new P2PManager(config.p2pUdp(), config.p2pTcp(), true,
                    source.p2pKey(), new P2PManager.Callbacks() {
                @Override
                public void sendRelayControl(byte type, byte[] payload) {
                    try {
                        source.sendFrame(type, 0, payload);
                    } catch (IOException e) {
                        log(LogLevel.WARN, "P2P 候选发送失败: " + safeMessage(e));
                    }
                }

                @Override
                public void sendRelayTcp(byte type, int session, byte[] payload) {
                    try {
                        source.sendFrame(type, session, payload);
                        if (type == Frame.TCP_DATA) {
                            addUp(payload.length);
                        }
                    } catch (IOException ignored) {
                        // relay may be gone
                    }
                }

                @Override
                public void deliverUdp(int session, byte[] payload) {
                    ClientSession local = byId.get(session);
                    if (local == null) {
                        return;
                    }
                    try {
                        udp.send(new DatagramPacket(payload, payload.length,
                                local.source.getAddress(), local.source.getPort()));
                    } catch (IOException e) {
                        log(LogLevel.WARN, "P2P UDP 回写失败: " + safeMessage(e));
                    }
                }

                @Override
                public void deliverTcp(byte type, int session, byte[] payload) {
                    handleTcpFrame(new Frame(type, session, payload));
                }

                @Override
                public void recordUp(int bytes) {
                    addUp(bytes);
                }

                @Override
                public void recordDown(int bytes) {
                    addDown(bytes);
                }

                @Override
                public void log(LogLevel level, String message) {
                    TunnelEngine.this.log(level, message);
                }
            });
            p2p = manager;
            manager.start();
        }

        private void stopP2P() {
            P2PManager current = p2p;
            p2p = null;
            if (current != null) {
                current.stop();
            }
        }

        private void readLoop(SecureChannel source) {
            try {
                while (active && channel == source) {
                    Frame frame = source.readFrame();
                    lastReceived = System.nanoTime();
                    if (frame.type == Frame.DATA) {
                        ClientSession session = byId.get(frame.session);
                        if (session != null) {
                            DatagramPacket packet = new DatagramPacket(frame.payload, frame.payload.length,
                                    session.source.getAddress(), session.source.getPort());
                            udp.send(packet);
                            addDown(frame.payload.length);
                        }
                    } else if (frame.type == Frame.CLOSE) {
                        removeSession(frame.session);
                    } else if (frame.type == Frame.PING) {
                        source.sendFrame(Frame.PONG, 0, EMPTY);
                    } else if (frame.type == Frame.TCP_DATA || frame.type == Frame.TCP_CLOSE) {
                        handleTcpFrame(frame);
                    } else if (frame.type == Frame.P2P_INFO) {
                        P2PManager current = p2p;
                        if (current != null) {
                            current.onRelayControl(frame);
                        }
                    } else if (frame.type == Frame.ERROR) {
                        log(LogLevel.WARN, "服务器提示: " + new String(frame.payload, StandardCharsets.UTF_8));
                    }
                }
            } catch (IOException e) {
                if (active && channel == source) {
                    log(LogLevel.WARN, "服务器连接已断开: " + safeMessage(e));
                    dropConnection("连接已断开");
                }
            }
        }

        private void dropConnection(String reason) {
            SecureChannel oldChannel;
            Transport oldTransport;
            synchronized (channelLock) {
                oldChannel = channel;
                oldTransport = tcpTransport;
                channel = null;
                tcpTransport = null;
            }
            if (oldChannel != null) {
                oldChannel.close();
            }
            if (oldTransport != null) {
                oldTransport.close();
            }
            stopP2P();
            clearSessions();
            queue.clear();
            if (active) {
                setState(TunnelState.WAITING, reason + "，正在重连…");
            }
        }

        private void udpLoop() {
            byte[] buffer = new byte[65_535];
            while (active) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    udp.receive(packet);
                } catch (IOException e) {
                    if (active) {
                        log(LogLevel.ERROR, "本地 UDP 监听失败: " + safeMessage(e));
                    }
                    break;
                }
                if (!active) {
                    break;
                }
                byte[] payload = Arrays.copyOf(packet.getData(), packet.getLength());
                InetSocketAddress source = (InetSocketAddress) packet.getSocketAddress();
                ClientSession session = bySource.get(source);
                if (session == null) {
                    if (bySource.size() >= config.maxSessions()) {
                        warnQueue("UDP 会话数达到上限 " + config.maxSessions() + "，丢弃新来源 " + source);
                        continue;
                    }
                    int id = nextSession.getAndIncrement();
                    if (id <= 0) {
                        nextSession.set(2);
                        id = 1;
                    }
                    session = new ClientSession(id, source);
                    bySource.put(source, session);
                    byId.put(id, session);
                    queue.offer(new Outbound(Frame.OPEN, id, EMPTY));
                    log(LogLevel.INFO, "新 UDP 会话 #" + id + " ← " + source);
                }
                session.lastActivity = System.nanoTime();
                P2PManager direct = p2p;
                if (direct != null && direct.sendUdp(session.id, payload)) {
                    continue;
                }
                if (!queue.offer(new Outbound(Frame.DATA, session.id, payload))) {
                    warnQueue("发送队列已满，丢弃一个 UDP 数据包");
                }
            }
        }

        private void tcpAcceptLoop() {
            while (active) {
                Socket socket;
                try {
                    socket = tcpServer.accept();
                } catch (IOException e) {
                    if (active) {
                        log(LogLevel.ERROR, "本地 TCP 监听失败: " + safeMessage(e));
                    }
                    break;
                }
                if (!active) {
                    closeQuietly(socket);
                    break;
                }
                if (channel == null) {
                    log(LogLevel.WARN, "收到本地 TCP 连接，但隧道尚未连接，已关闭");
                    closeQuietly(socket);
                    continue;
                }
                if (tcpSessions.size() >= config.maxSessions()) {
                    log(LogLevel.WARN, "TCP 会话数达到上限，拒绝 " + socket.getRemoteSocketAddress());
                    closeQuietly(socket);
                    continue;
                }
                int id = nextTcpSession.getAndIncrement();
                if (id <= 0) {
                    nextTcpSession.set(2);
                    id = 1;
                }
                final LocalTcpSession session;
                try {
                    session = new LocalTcpSession(id, socket);
                } catch (IOException e) {
                    closeQuietly(socket);
                    continue;
                }
                tcpSessions.put(id, session);
                try {
                    P2PManager direct = p2p;
                    if (direct == null || !direct.sendTcp(Frame.TCP_OPEN, id, EMPTY)) {
                        channel.sendFrame(Frame.TCP_OPEN, id, EMPTY);
                    }
                } catch (IOException e) {
                    tcpSessions.remove(id);
                    session.close();
                    continue;
                }
                log(LogLevel.INFO, "新 TCP 会话 #" + id + " ← " + socket.getRemoteSocketAddress());
                thread("udp2tcp-client-tcp-" + id, new Runnable() {
                    @Override
                    public void run() {
                        tcpReadLoop(session);
                    }
                }).start();
            }
        }

        private void tcpReadLoop(LocalTcpSession session) {
            try {
                InputStream input = session.socket.getInputStream();
                byte[] buffer = new byte[16 * 1024];
                while (active && !session.closed) {
                    int count = input.read(buffer);
                    if (count < 0) {
                        closeTcpSession(session.id, true);
                        return;
                    }
                    if (count == 0) {
                        continue;
                    }
                    SecureChannel current = channel;
                    if (current == null) {
                        closeTcpSession(session.id, false);
                        return;
                    }
                    byte[] data = Arrays.copyOf(buffer, count);
                    P2PManager direct = p2p;
                    if (direct == null || !direct.sendTcp(Frame.TCP_DATA, session.id, data)) {
                        current.sendFrame(Frame.TCP_DATA, session.id, data);
                        addUp(count);
                    }
                    session.lastActivity = System.nanoTime();
                }
            } catch (IOException e) {
                if (active && !session.closed) {
                    log(LogLevel.WARN, "本地 TCP 会话 #" + session.id + " 断开: " + safeMessage(e));
                }
                closeTcpSession(session.id, true);
            }
        }

        private void handleTcpFrame(Frame frame) {
            LocalTcpSession session = tcpSessions.get(frame.session);
            if (session == null) {
                return;
            }
            if (frame.type == Frame.TCP_CLOSE) {
                closeTcpSession(frame.session, false);
                return;
            }
            if (frame.type == Frame.TCP_DATA && frame.payload.length > 0) {
                try {
                    session.output.write(frame.payload);
                    session.output.flush();
                    addDown(frame.payload.length);
                    session.lastActivity = System.nanoTime();
                } catch (IOException e) {
                    closeTcpSession(frame.session, true);
                }
            }
        }

        private void closeTcpSession(int id, boolean notifyPeer) {
            LocalTcpSession session = tcpSessions.remove(id);
            if (session == null) {
                return;
            }
            session.close();
            if (notifyPeer) {
                SecureChannel current = channel;
                if (current != null) {
                    try {
                        P2PManager direct = p2p;
                        if (direct == null || !direct.sendTcp(Frame.TCP_CLOSE, id, EMPTY)) {
                            current.sendFrame(Frame.TCP_CLOSE, id, EMPTY);
                        }
                    } catch (IOException ignored) {
                        // connection is probably gone
                    }
                }
            }
        }

        private void closeAllTcpSessions() {
            for (LocalTcpSession session : tcpSessions.values()) {
                session.close();
            }
            tcpSessions.clear();
        }

        private void expireSessions(long now) {
            long idleNanos = TimeUnit.MILLISECONDS.toNanos(config.sessionIdleMs());
            for (ClientSession session : byId.values()) {
                if (now - session.lastActivity > idleNanos) {
                    byId.remove(session.id);
                    bySource.remove(session.source);
                    queue.offer(new Outbound(Frame.CLOSE, session.id, EMPTY));
                    log(LogLevel.INFO, "UDP 会话 #" + session.id + " 空闲超时，已关闭");
                }
            }
        }

        private void removeSession(int id) {
            ClientSession session = byId.remove(id);
            if (session != null) {
                bySource.remove(session.source);
            }
        }

        private void clearSessions() {
            byId.clear();
            bySource.clear();
            closeAllTcpSessions();
        }

        private void warnQueue(String message) {
            long now = System.currentTimeMillis();
            if (now - lastQueueWarning > 5000) {
                lastQueueWarning = now;
                log(LogLevel.WARN, message);
            }
        }

        @Override
        public void stop() {
            active = false;
            try {
                tcpServer.close();
            } catch (IOException ignored) {
                // best effort
            }
            udp.close();
            closeAllTcpSessions();
            dropConnection("已停止");
            queue.clear();
            if (worker != null) {
                worker.interrupt();
            }
            join(worker, 1200);
            join(reader, 800);
            join(tcpAcceptor, 800);
        }

        @Override
        public void housekeep() {
            if (active && channel != null) {
                expireSessions(System.nanoTime());
            }
        }

        @Override
        public int sessionCount() {
            return byId.size() + tcpSessions.size();
        }

        @Override
        public int udpSessionCount() {
            return byId.size();
        }

        @Override
        public int tcpSessionCount() {
            return tcpSessions.size();
        }

        @Override
        public int clientCount() {
            return channel == null ? 0 : 1;
        }

        @Override
        public boolean peerConnected() {
            return channel != null;
        }
    }

    private final class ServerRuntime implements Runtime {
        private final ServerSocket server;
        private final InetSocketAddress target;
        private final Set<ClientConn> clients = Collections.newSetFromMap(
                new ConcurrentHashMap<ClientConn, Boolean>());
        private final AtomicInteger connectedClients = new AtomicInteger();
        private volatile boolean active;
        private Thread acceptThread;

        ServerRuntime() throws IOException {
            InetAddress targetAddress = InetAddress.getByName(config.targetHost());
            this.target = new InetSocketAddress(targetAddress, config.targetPort());
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getByName(config.bindHost()), config.bindPort()), 50);
            this.server = socket;
        }

        @Override
        public void start() {
            active = true;
            log(LogLevel.INFO, "TCP / WebSocket 监听 " + config.localEndpoint() + " → UDP "
                    + config.targetHost() + ":" + config.targetPort()
                    + (config.encrypted() ? " · 已启用加密" : " · 未加密"));
            setState(TunnelState.WAITING, "TCP 监听中 · 等待客户端连接");
            acceptThread = thread("udp2tcp-server-accept", new Runnable() {
                @Override
                public void run() {
                    acceptLoop();
                }
            });
            acceptThread.start();
        }

        private void acceptLoop() {
            while (active) {
                try {
                    final Socket socket = server.accept();
                    if (clients.size() >= MAX_CLIENTS) {
                        log(LogLevel.WARN, "客户端数量达到上限，拒绝 " + socket.getRemoteSocketAddress());
                        socket.close();
                        continue;
                    }
                    final ClientConn connection = new ClientConn(socket);
                    clients.add(connection);
                    thread("udp2tcp-server-client", new Runnable() {
                        @Override
                        public void run() {
                            connection.run();
                        }
                    }).start();
                } catch (IOException e) {
                    if (active) {
                        log(LogLevel.ERROR, "TCP 监听失败: " + safeMessage(e));
                        setState(TunnelState.ERROR, "TCP 监听失败: " + safeMessage(e));
                    }
                    break;
                }
            }
        }

        private void updateClientState() {
            if (!active) {
                return;
            }
            int count = connectedClients.get();
            if (count <= 0) {
                setState(TunnelState.WAITING, "TCP 监听中 · 等待客户端连接");
            } else {
                setState(TunnelState.CONNECTED, "已连接 " + count + " 个客户端");
            }
        }

        private final class ClientConn {
            private final Socket socket;
            private final Map<Integer, ServerSession> sessions = new ConcurrentHashMap<Integer, ServerSession>();
            private final Map<Integer, RemoteTcpSession> tcpSessions =
                    new ConcurrentHashMap<Integer, RemoteTcpSession>();
            private volatile SecureChannel channel;
            private volatile Transport transport;
            private volatile P2PManager p2p;
            private volatile boolean open = true;
            private final AtomicLong lastWarning = new AtomicLong();

            ClientConn(Socket socket) {
                this.socket = socket;
            }

            void run() {
                String remote = String.valueOf(socket.getRemoteSocketAddress());
                try {
                    socket.setTcpNoDelay(true);
                    socket.setKeepAlive(true);
                    socket.setSoTimeout(10_000);
                    log(LogLevel.INFO, "隧道客户端接入 " + remote);
                    Transport accepted = TransportFactory.acceptServer(socket);
                    if (accepted == null) {
                        log(LogLevel.INFO, "HTTP 健康检查来自 " + remote);
                        return;
                    }
                    transport = accepted;
                    SecureChannel next = SecureChannel.acceptServer(accepted, config.secret());
                    accepted.setSoTimeout(0);
                    channel = next;
                    connectedClients.incrementAndGet();
                    updateClientState();
                    log(LogLevel.SUCCESS, "客户端认证成功 " + remote + " · " + accepted.description()
                            + (next.isEncrypted() ? " · AES-256-GCM 加密" : " · 未加密"));
                    startP2P(next);
                    readLoop(next);
                } catch (IOException e) {
                    if (active && open) {
                        log(LogLevel.WARN, "客户端握手/连接失败 " + remote + ": " + safeMessage(e));
                    }
                } finally {
                    open = false;
                    stopP2P();
                    closeSessions();
                    SecureChannel current = channel;
                    if (current != null) {
                        current.close();
                    }
                    Transport currentTransport = transport;
                    if (currentTransport != null) {
                        currentTransport.close();
                    }
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                        // best effort
                    }
                    clients.remove(this);
                    if (channel != null) {
                        connectedClients.decrementAndGet();
                    }
                    channel = null;
                    updateClientState();
                    log(LogLevel.INFO, "客户端已断开 " + remote);
                }
            }

            private void startP2P(final SecureChannel source) {
                if (!config.p2pUdp() && !config.p2pTcp()) {
                    return;
                }
                P2PManager manager = new P2PManager(config.p2pUdp(), config.p2pTcp(), false,
                        source.p2pKey(), new P2PManager.Callbacks() {
                    @Override
                    public void sendRelayControl(byte type, byte[] payload) {
                        try {
                            source.sendFrame(type, 0, payload);
                        } catch (IOException e) {
                            log(LogLevel.WARN, "P2P 候选发送失败: " + safeMessage(e));
                        }
                    }

                    @Override
                    public void sendRelayTcp(byte type, int session, byte[] payload) {
                        try {
                            source.sendFrame(type, session, payload);
                            if (type == Frame.TCP_DATA) {
                                addDown(payload.length);
                            }
                        } catch (IOException ignored) {
                            // relay may be gone
                        }
                    }

                    @Override
                    public void deliverUdp(int session, byte[] payload) {
                        ServerSession targetSession = sessions.get(session);
                        if (targetSession == null) {
                            try {
                                targetSession = createSession(session);
                            } catch (IOException e) {
                                return;
                            }
                        }
                        try {
                            targetSession.socket.send(new DatagramPacket(payload, payload.length));
                            targetSession.lastActivity = System.nanoTime();
                        } catch (IOException e) {
                            closeSession(session, true);
                        }
                    }

                    @Override
                    public void deliverTcp(byte type, int session, byte[] payload) {
                        if (type == Frame.TCP_OPEN) {
                            openTcpSession(session, source);
                        } else if (type == Frame.TCP_DATA) {
                            handleTcpData(session, payload, false);
                        } else if (type == Frame.TCP_CLOSE) {
                            closeTcpSession(session, false);
                        }
                    }

                    @Override
                    public void recordUp(int bytes) {
                        addUp(bytes);
                    }

                    @Override
                    public void recordDown(int bytes) {
                        addDown(bytes);
                    }

                    @Override
                    public void log(LogLevel level, String message) {
                        TunnelEngine.this.log(level, message);
                    }
                });
                p2p = manager;
                manager.start();
            }

            private void stopP2P() {
                P2PManager current = p2p;
                p2p = null;
                if (current != null) {
                    current.stop();
                }
            }

            private void readLoop(SecureChannel source) throws IOException {
                while (active && open) {
                    Frame frame = source.readFrame();
                    if (frame.type == Frame.DATA) {
                        handleData(frame, source);
                    } else if (frame.type == Frame.OPEN) {
                        log(LogLevel.INFO, "客户端会话 #" + frame.session + " 打开");
                    } else if (frame.type == Frame.CLOSE) {
                        closeSession(frame.session, true);
                    } else if (frame.type == Frame.PING) {
                        source.sendFrame(Frame.PONG, 0, EMPTY);
                    } else if (frame.type == Frame.TCP_OPEN) {
                        openTcpSession(frame.session, source);
                    } else if (frame.type == Frame.TCP_DATA) {
                        handleTcpData(frame.session, frame.payload, true);
                    } else if (frame.type == Frame.TCP_CLOSE) {
                        closeTcpSession(frame.session, false);
                    } else if (frame.type == Frame.P2P_INFO) {
                        P2PManager current = p2p;
                        if (current != null) {
                            current.onRelayControl(frame);
                        }
                    } else if (frame.type == Frame.ERROR) {
                        log(LogLevel.WARN, "客户端提示: " + new String(frame.payload, StandardCharsets.UTF_8));
                    }
                }
            }

            private void openTcpSession(final int id, final SecureChannel source) {
                if (tcpSessions.size() >= config.maxSessions()) {
                    sendTcpClose(source, id);
                    warn("TCP 会话数达到上限，拒绝新连接");
                    return;
                }
                final Socket targetSocket = new Socket();
                try {
                    targetSocket.setTcpNoDelay(true);
                    targetSocket.setKeepAlive(true);
                    targetSocket.connect(new InetSocketAddress(config.targetHost(), config.targetPort()),
                            config.connectTimeoutMs());
                    final RemoteTcpSession session = new RemoteTcpSession(id, targetSocket);
                    RemoteTcpSession existing = tcpSessions.putIfAbsent(id, session);
                    if (existing != null) {
                        session.close();
                        return;
                    }
                    log(LogLevel.INFO, "TCP 会话 #" + id + " → "
                            + config.targetHost() + ":" + config.targetPort());
                    thread("udp2tcp-server-tcp-" + id, new Runnable() {
                        @Override
                        public void run() {
                            tcpReadLoop(session, source);
                        }
                    }).start();
                } catch (IOException e) {
                    closeQuietly(targetSocket);
                    warn("连接目标 TCP 失败: " + safeMessage(e));
                    sendTcpClose(source, id);
                }
            }

            private void tcpReadLoop(RemoteTcpSession session, SecureChannel source) {
                try {
                    byte[] buffer = new byte[16 * 1024];
                    while (active && open && !session.closed) {
                        int count = session.input.read(buffer);
                        if (count < 0) {
                            closeTcpSession(session.id, true);
                            return;
                        }
                        if (count == 0) {
                            continue;
                        }
                        byte[] data = Arrays.copyOf(buffer, count);
                        P2PManager direct = p2p;
                        if (direct == null || !direct.sendTcp(Frame.TCP_DATA, session.id, data)) {
                            source.sendFrame(Frame.TCP_DATA, session.id, data);
                            addDown(count);
                        }
                        session.lastActivity = System.nanoTime();
                    }
                } catch (IOException e) {
                    if (active && open && !session.closed) {
                        warn("目标 TCP 会话 #" + session.id + " 断开: " + safeMessage(e));
                    }
                    closeTcpSession(session.id, true);
                }
            }

            private void handleTcpData(int id, byte[] payload, boolean count) {
                RemoteTcpSession session = tcpSessions.get(id);
                if (session == null || payload.length == 0) {
                    return;
                }
                try {
                    session.output.write(payload);
                    session.output.flush();
                    if (count) {
                        addUp(payload.length);
                    }
                    session.lastActivity = System.nanoTime();
                } catch (IOException e) {
                    closeTcpSession(id, true);
                }
            }

            private void sendTcpClose(SecureChannel source, int id) {
                if (source == null) {
                    return;
                }
                try {
                    source.sendFrame(Frame.TCP_CLOSE, id, EMPTY);
                } catch (IOException ignored) {
                    // connection is probably gone
                }
            }

            private void closeTcpSession(int id, boolean notifyPeer) {
                RemoteTcpSession session = tcpSessions.remove(id);
                if (session == null) {
                    return;
                }
                session.close();
                if (notifyPeer) {
                    P2PManager direct = p2p;
                    if (direct == null || !direct.sendTcp(Frame.TCP_CLOSE, id, EMPTY)) {
                        sendTcpClose(channel, id);
                    }
                }
            }

            private void handleData(Frame frame, SecureChannel source) {
                ServerSession session = sessions.get(frame.session);
                if (session == null) {
                    if (sessions.size() >= config.maxSessions()) {
                        warn("会话数达到上限，丢弃数据");
                        return;
                    }
                    try {
                        session = createSession(frame.session);
                    } catch (IOException e) {
                        warn("创建 UDP 会话失败: " + safeMessage(e));
                        sendError(source, "目标 UDP 不可用: " + safeMessage(e));
                        return;
                    }
                }
                try {
                    session.socket.send(new DatagramPacket(frame.payload, frame.payload.length));
                    session.lastActivity = System.nanoTime();
                    addUp(frame.payload.length);
                } catch (IOException e) {
                    warn("转发到目标 UDP 失败: " + safeMessage(e));
                    closeSession(frame.session, true);
                }
            }

            private ServerSession createSession(final int id) throws IOException {
                DatagramSocket socket = new DatagramSocket();
                socket.setReceiveBufferSize(1024 * 1024);
                socket.connect(target.getAddress(), target.getPort());
                final ServerSession session = new ServerSession(id, socket);
                ServerSession existing = sessions.putIfAbsent(id, session);
                if (existing != null) {
                    session.close();
                    return existing;
                }
                log(LogLevel.INFO, "UDP 会话 #" + id + " → " + target);
                thread("udp2tcp-server-udp-" + id, new Runnable() {
                    @Override
                    public void run() {
                        udpLoop(session);
                    }
                }).start();
                return session;
            }

            private void udpLoop(ServerSession session) {
                byte[] buffer = new byte[65_535];
                while (active && open && !session.closed) {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    try {
                        session.socket.receive(packet);
                    } catch (PortUnreachableException e) {
                        if (active && open) {
                            sendError(channel, "目标 UDP 端口不可达");
                            warn("目标 UDP 端口不可达，关闭会话 #" + session.id);
                            closeSession(session.id, true);
                        }
                        break;
                    } catch (IOException e) {
                        if (active && open && !session.closed) {
                            warn("读取目标 UDP 失败: " + safeMessage(e));
                        }
                        break;
                    }
                    if (packet.getLength() == 0) {
                        continue;
                    }
                    byte[] payload = Arrays.copyOf(packet.getData(), packet.getLength());
                    try {
                        SecureChannel current = channel;
                        if (current == null) {
                            break;
                        }
                        P2PManager direct = p2p;
                        if (direct != null && direct.sendUdp(session.id, payload)) {
                            session.lastActivity = System.nanoTime();
                            continue;
                        }
                        current.sendFrame(Frame.DATA, session.id, payload);
                        session.lastActivity = System.nanoTime();
                        addDown(payload.length);
                    } catch (IOException e) {
                        break;
                    }
                }
            }

            private void closeSession(int id, boolean notifyPeer) {
                ServerSession session = sessions.remove(id);
                if (session != null) {
                    session.close();
                    if (notifyPeer) {
                        SecureChannel current = channel;
                        if (current != null) {
                            try {
                                current.sendFrame(Frame.CLOSE, id, EMPTY);
                            } catch (IOException ignored) {
                                // The connection is probably gone.
                            }
                        }
                    }
                }
            }

            private void closeSessions() {
                List<Integer> ids = new ArrayList<Integer>(sessions.keySet());
                for (Integer id : ids) {
                    closeSession(id, false);
                }
                List<Integer> tcpIds = new ArrayList<Integer>(tcpSessions.keySet());
                for (Integer id : tcpIds) {
                    closeTcpSession(id, false);
                }
            }

            void housekeep() {
                long now = System.nanoTime();
                long idleNanos = TimeUnit.MILLISECONDS.toNanos(config.sessionIdleMs());
                for (ServerSession session : sessions.values()) {
                    if (now - session.lastActivity > idleNanos) {
                        closeSession(session.id, true);
                        log(LogLevel.INFO, "UDP 会话 #" + session.id + " 空闲超时，已关闭");
                    }
                }
            }

            private void sendError(SecureChannel target, String message) {
                if (target == null) {
                    return;
                }
                try {
                    target.sendFrame(Frame.ERROR, 0, message.getBytes(StandardCharsets.UTF_8));
                } catch (IOException ignored) {
                    // best effort
                }
            }

            private void warn(String message) {
                long now = System.currentTimeMillis();
                long last = lastWarning.get();
                if (now - last > 5000 && lastWarning.compareAndSet(last, now)) {
                    log(LogLevel.WARN, message);
                }
            }
        }

        @Override
        public void stop() {
            active = false;
            try {
                server.close();
            } catch (IOException ignored) {
                // best effort
            }
            List<ClientConn> snapshot = new ArrayList<ClientConn>(clients);
            for (ClientConn client : snapshot) {
                client.open = false;
                SecureChannel channel = client.channel;
                if (channel != null) {
                    channel.close();
                }
                try {
                    client.socket.close();
                } catch (IOException ignored) {
                    // best effort
                }
                client.stopP2P();
                client.closeSessions();
            }
            join(acceptThread, 1000);
            clients.clear();
        }

        @Override
        public void housekeep() {
            for (ClientConn client : clients) {
                client.housekeep();
            }
        }

        @Override
        public int sessionCount() {
            int total = 0;
            for (ClientConn client : clients) {
                total += client.sessions.size() + client.tcpSessions.size();
            }
            return total;
        }

        @Override
        public int udpSessionCount() {
            int total = 0;
            for (ClientConn client : clients) {
                total += client.sessions.size();
            }
            return total;
        }

        @Override
        public int tcpSessionCount() {
            int total = 0;
            for (ClientConn client : clients) {
                total += client.tcpSessions.size();
            }
            return total;
        }

        @Override
        public int clientCount() {
            return connectedClients.get();
        }

        @Override
        public boolean peerConnected() {
            return connectedClients.get() > 0;
        }
    }

    private static final class ClientSession {
        final int id;
        final InetSocketAddress source;
        volatile long lastActivity = System.nanoTime();

        ClientSession(int id, InetSocketAddress source) {
            this.id = id;
            this.source = source;
        }
    }

    private static final class LocalTcpSession {
        final int id;
        final Socket socket;
        final OutputStream output;
        volatile boolean closed;
        volatile long lastActivity = System.nanoTime();

        LocalTcpSession(int id, Socket socket) throws IOException {
            this.id = id;
            this.socket = socket;
            this.socket.setTcpNoDelay(true);
            this.output = socket.getOutputStream();
        }

        void close() {
            closed = true;
            closeQuietly(socket);
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // best effort
        }
    }

    private static final class ServerSession {
        final int id;
        final DatagramSocket socket;
        volatile long lastActivity = System.nanoTime();
        volatile boolean closed;

        ServerSession(int id, DatagramSocket socket) {
            this.id = id;
            this.socket = socket;
        }

        void close() {
            closed = true;
            socket.close();
        }
    }

    private static final class RemoteTcpSession {
        final int id;
        final Socket socket;
        final InputStream input;
        final OutputStream output;
        volatile boolean closed;
        volatile long lastActivity = System.nanoTime();

        RemoteTcpSession(int id, Socket socket) throws IOException {
            this.id = id;
            this.socket = socket;
            this.input = socket.getInputStream();
            this.output = socket.getOutputStream();
        }

        void close() {
            closed = true;
            closeQuietly(socket);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
