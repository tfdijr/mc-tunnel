package io.udp2tcp.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Optional direct UDP path, negotiated over the authenticated relay.
 *
 * <p>The relay is always connected first. Both ends discover a UDP mapping
 * through STUN, exchange it over the relay, and try UDP hole punching. UDP
 * payloads use the direct datagram path when it is healthy; TCP tunnel frames
 * use a small stop-and-wait ordered layer over the same path. Every failure
 * falls back to the relay.</p>
 */
final class P2PManager {
    private static final byte[] MAGIC = new byte[]{'P', '2', 'P', '1'};
    private static final byte[] PROBE = new byte[]{'P', '2', 'P', 'P'};
    private static final int KIND_UDP = 1;
    private static final int KIND_TCP = 2;
    private static final int KIND_ACK = 3;
    private static final int KIND_PING = 4;
    private static final int KIND_PONG = 5;
    private static final int MAX_DATAGRAM = 1400;
    private static final int MAX_UDP_PAYLOAD = 1200;
    private static final int TCP_CHUNK = 900;

    interface Callbacks {
        void sendRelayControl(byte type, byte[] payload);

        void sendRelayTcp(byte type, int session, byte[] payload);

        void deliverUdp(int session, byte[] payload);

        void deliverTcp(byte type, int session, byte[] payload);

        void recordUp(int bytes);

        void recordDown(int bytes);

        void log(LogLevel level, String message);
    }

    private final boolean udpEnabled;
    private final boolean tcpEnabled;
    private final boolean clientSide;
    private final byte[] key;
    private final Callbacks callbacks;
    private final SecureRandom random = new SecureRandom();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean active = new AtomicBoolean();
    private final AtomicLong udpSeq = new AtomicLong();
    private final AtomicLong tcpSeq = new AtomicLong(1);
    private final AtomicLong tcpAck = new AtomicLong();
    private final AtomicLong probesSent = new AtomicLong();
    private final AtomicLong probeRequestsReceived = new AtomicLong();
    private final AtomicLong probeRepliesReceived = new AtomicLong();
    private final AtomicLong encryptedReceived = new AtomicLong();
    private final AtomicLong peerCandidateMessages = new AtomicLong();
    private final AtomicBoolean diagnosisLogged = new AtomicBoolean();
    private volatile boolean publicCandidate;
    private final Object ackLock = new Object();
    private final Object tcpReceiveLock = new Object();
    private final BlockingQueue<TcpItem> tcpQueue = new LinkedBlockingQueue<TcpItem>(512);
    private final Map<Long, TcpItem> tcpPending = new TreeMap<Long, TcpItem>();
    private final byte[] ownToken = new byte[8];
    private volatile byte[] peerToken;
    private final byte[] noncePrefix = new byte[4];
    private final List<InetSocketAddress> peerCandidates =
            Collections.synchronizedList(new ArrayList<InetSocketAddress>());
    private DatagramSocket socket;
    private Thread receiver;
    private Thread initiator;
    private Thread probeThread;
    private Thread tcpSender;
    private Thread watchdog;
    private volatile InetSocketAddress peerAddress;
    private volatile long lastReceive;
    private volatile long tcpExpected = 1;
    private long sendNonce;
    private Cipher encryptCipher;
    private Cipher decryptCipher;

    P2PManager(boolean udpEnabled, boolean tcpEnabled, boolean clientSide,
               byte[] key, Callbacks callbacks) {
        this.udpEnabled = udpEnabled;
        this.tcpEnabled = tcpEnabled;
        this.clientSide = clientSide;
        this.key = key;
        this.callbacks = callbacks;
    }

    boolean started() {
        return running.get();
    }

    boolean active() {
        return active.get();
    }

    void start() {
        if ((!udpEnabled && !tcpEnabled) || running.get()) {
            return;
        }
        try {
            socket = new DatagramSocket(0);
            socket.setReceiveBufferSize(256 * 1024);
            random.nextBytes(ownToken);
            random.nextBytes(noncePrefix);
            encryptCipher = Cipher.getInstance("AES/GCM/NoPadding");
            decryptCipher = Cipher.getInstance("AES/GCM/NoPadding");
        } catch (Exception e) {
            log(LogLevel.WARN, "P2P 初始化失败: " + message(e));
            return;
        }
        running.set(true);
        initiator = thread("udp2tcp-p2p-init", new Runnable() {
            @Override
            public void run() {
                initLoop();
            }
        });
        initiator.start();
        watchdog = thread("udp2tcp-p2p-watchdog", new Runnable() {
            @Override
            public void run() {
                sleep(15_000);
                if (running.get() && !active.get() && probeThread == null) {
                    diagnose("15 秒未建立直连");
                }
            }
        });
        watchdog.start();
        if (tcpEnabled) {
            tcpSender = thread("udp2tcp-p2p-tcp", new Runnable() {
                @Override
                public void run() {
                    tcpSendLoop();
                }
            });
            tcpSender.start();
        }
    }

    void stop() {
        running.set(false);
        active.set(false);
        if (socket != null) {
            socket.close();
        }
        join(receiver);
        join(initiator);
        join(probeThread);
        join(watchdog);
        join(tcpSender);
        tcpQueue.clear();
    }

    void onRelayControl(Frame frame) {
        if (frame.type != Frame.P2P_INFO || !running.get()) {
            return;
        }
        try {
            String[] parts = new String(frame.payload, StandardCharsets.UTF_8).split("\\|");
            if (parts.length < 5) {
                return;
            }
            String tokenHex = parts[0];
            if (!tokenHex.equals(hex(ownToken))) {
                peerToken = unhex(tokenHex);
                addCandidate(parts[1], parts[2]);
                addCandidate(parts[3], parts[4]);
                peerCandidateMessages.incrementAndGet();
                startProbe();
                log(LogLevel.INFO, "收到 P2P 候选地址，开始 UDP 打洞");
            }
        } catch (Exception e) {
            log(LogLevel.WARN, "P2P 候选解析失败: " + message(e));
        }
    }

    boolean sendUdp(int session, byte[] payload) {
        if (!active.get() || !udpEnabled || payload.length > MAX_UDP_PAYLOAD) {
            return false;
        }
        try {
            sendPacket(KIND_UDP, session, udpSeq.incrementAndGet(), 0, Frame.DATA, payload);
            recordSent(payload.length);
            return true;
        } catch (IOException e) {
            deactivate("UDP 直连发送失败");
            return false;
        }
    }

    boolean sendTcp(byte type, int session, byte[] payload) {
        if (!active.get() || !tcpEnabled) {
            return false;
        }
        TcpItem item = new TcpItem(type, session, payload);
        if (!tcpQueue.offer(item)) {
            return false;
        }
        return true;
    }

    private synchronized void ensureReceiver() {
        if (receiver == null && running.get()) {
            receiver = thread("udp2tcp-p2p-recv", new Runnable() {
                @Override
                public void run() {
                    receiveLoop();
                }
            });
            receiver.start();
        }
    }

    private void initLoop() {
        ensureReceiver();
        String localIp = localIpv4();
        int localPort = socket.getLocalPort();
        sendCandidate("", "", localIp, localPort);
        log(LogLevel.INFO, "P2P 已提交本地候选 UDP " + localIp + ":" + localPort);
        try {
            InetSocketAddress publicAddress = discoverStun();
            if (publicAddress == null) {
                log(LogLevel.WARN, "P2P STUN 未取得公网映射，仅使用本地候选地址");
                return;
            }
            String publicIp = publicAddress.getAddress().getHostAddress();
            String publicPort = String.valueOf(publicAddress.getPort());
            publicCandidate = true;
            sendCandidate(publicIp, publicPort, localIp, localPort);
            log(LogLevel.INFO, "P2P 已提交公网候选 " + publicIp + ":" + publicPort);
        } catch (Exception e) {
            log(LogLevel.WARN, "P2P 公网地址发现失败: " + message(e));
        }
    }

    private void sendCandidate(String publicIp, String publicPort, String localIp, int localPort) {
        String info = hex(ownToken) + "|" + publicIp + "|" + publicPort + "|"
                + localIp + "|" + localPort;
        try {
            callbacks.sendRelayControl(Frame.P2P_INFO, info.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log(LogLevel.WARN, "P2P 候选地址发送失败: " + message(e));
        }
    }

    private void startProbe() {
        ensureReceiver();
        if (probeThread != null) {
            return;
        }
        probeThread = thread("udp2tcp-p2p-probe", new Runnable() {
            @Override
            public void run() {
                probeLoop();
            }
        });
        probeThread.start();
    }

    private void probeLoop() {
        long start = System.currentTimeMillis();
        while (running.get()) {
            List<InetSocketAddress> copy = new ArrayList<InetSocketAddress>(peerCandidates);
            byte[] probe = new byte[PROBE.length + ownToken.length];
            System.arraycopy(PROBE, 0, probe, 0, PROBE.length);
            System.arraycopy(ownToken, 0, probe, PROBE.length, ownToken.length);
            for (InetSocketAddress address : copy) {
                try {
                    socket.send(new DatagramPacket(probe, probe.length, address));
                    probesSent.incrementAndGet();
                } catch (IOException ignored) {
                    // keep trying other candidates
                }
            }
            if (active.get()) {
                if (System.currentTimeMillis() - lastReceive > 15_000) {
                    deactivate("P2P 心跳超时");
                } else {
                    try {
                        sendPacket(KIND_PING, 0, 0, 0, (byte) 0, new byte[0]);
                    } catch (IOException e) {
                        deactivate("P2P 心跳失败");
                    }
                }
                sleep(3000);
            } else {
                if (System.currentTimeMillis() - start > 20_000) {
                    diagnose("20 秒打洞超时");
                    return;
                }
                sleep(300);
            }
        }
    }

    private void receiveLoop() {
        byte[] buffer = new byte[2048];
        while (running.get()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (running.get()) {
                    log(LogLevel.WARN, "P2P UDP 接收失败: " + message(e));
                }
                return;
            }
            byte[] data = new byte[packet.getLength()];
            System.arraycopy(packet.getData(), 0, data, 0, data.length);
            InetSocketAddress source = (InetSocketAddress) packet.getSocketAddress();
            if (startsWith(data, PROBE)) {
                handleProbe(data, source);
            } else {
                handleEncrypted(data, source);
            }
        }
    }

    private void handleProbe(byte[] data, InetSocketAddress source) {
        if (data.length < PROBE.length + ownToken.length) {
            return;
        }
        byte[] token = new byte[8];
        System.arraycopy(data, PROBE.length, token, 0, 8);
        boolean fromPeer = peerToken != null && matches(token, peerToken);
        boolean response = matches(token, ownToken);
        if (!fromPeer && !response) {
            return;
        }
        if (fromPeer) {
            probeRequestsReceived.incrementAndGet();
        }
        if (response) {
            probeRepliesReceived.incrementAndGet();
        }
        peerAddress = source;
        if (fromPeer) {
            byte[] reply = new byte[PROBE.length + ownToken.length];
            System.arraycopy(PROBE, 0, reply, 0, PROBE.length);
            System.arraycopy(ownToken, 0, reply, PROBE.length, ownToken.length);
            try {
                socket.send(new DatagramPacket(reply, reply.length, source));
            } catch (IOException ignored) {
                // best effort
            }
        }
        if (active.compareAndSet(false, true)) {
            lastReceive = System.currentTimeMillis();
            diagnosisLogged.set(false);
            log(LogLevel.SUCCESS, "P2P 直连已建立: " + source);
        } else {
            lastReceive = System.currentTimeMillis();
        }
    }

    private void handleEncrypted(byte[] data, InetSocketAddress source) {
        if (data.length < 4 + 1 + 12 + 16 || !startsWith(data, MAGIC)) {
            return;
        }
        try {
            int kind = data[4] & 0xFF;
            byte[] nonce = new byte[12];
            System.arraycopy(data, 5, nonce, 0, 12);
            byte[] sealed = new byte[data.length - 17];
            System.arraycopy(data, 17, sealed, 0, sealed.length);
            decryptCipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            byte[] plain = decryptCipher.doFinal(sealed);
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain));
            int session = in.readInt();
            long seq = in.readLong();
            long ack = in.readLong();
            byte frameType = in.readByte();
            int length = in.readInt();
            if (length < 0 || length > 16_000) {
                return;
            }
            byte[] payload = new byte[length];
            in.readFully(payload);
            encryptedReceived.incrementAndGet();
            lastReceive = System.currentTimeMillis();
            peerAddress = source;
            if (kind == KIND_PING) {
                sendPacket(KIND_PONG, 0, 0, 0, (byte) 0, new byte[0]);
                if (active.compareAndSet(false, true)) {
                    diagnosisLogged.set(false);
                    log(LogLevel.SUCCESS, "P2P 直连已确认: " + source);
                }
            } else if (kind == KIND_PONG) {
                if (active.compareAndSet(false, true)) {
                    diagnosisLogged.set(false);
                    log(LogLevel.SUCCESS, "P2P 直连已确认: " + source);
                }
            } else if (kind == KIND_UDP) {
                if (udpEnabled) {
                    callbacks.deliverUdp(session, payload);
                    recordReceived(payload.length);
                }
            } else if (kind == KIND_TCP) {
                if (tcpEnabled) {
                    receiveTcp(session, seq, frameType, payload);
                }
            } else if (kind == KIND_ACK) {
                if (ack > tcpAck.get()) {
                    tcpAck.set(ack);
                    synchronized (ackLock) {
                        ackLock.notifyAll();
                    }
                }
            }
        } catch (Exception e) {
            // Authentication failure / malformed packet: ignore this datagram.
        }
    }

    private void receiveTcp(int session, long seq, byte frameType, byte[] payload) {
        synchronized (tcpReceiveLock) {
            if (seq == tcpExpected) {
                callbacks.deliverTcp(frameType, session, payload);
                if (frameType == Frame.TCP_DATA) {
                    recordReceived(payload.length);
                }
                tcpExpected++;
                while (tcpPending.containsKey(tcpExpected)) {
                    TcpItem item = tcpPending.remove(tcpExpected);
                    callbacks.deliverTcp(item.type, item.session, item.payload);
                    if (item.type == Frame.TCP_DATA) {
                        recordReceived(item.payload.length);
                    }
                    tcpExpected++;
                }
                sendAck(tcpExpected - 1);
            } else if (seq > tcpExpected) {
                tcpPending.put(seq, new TcpItem(frameType, session, payload));
                sendAck(tcpExpected - 1);
            } else {
                sendAck(tcpExpected - 1);
            }
        }
    }

    private void sendAck(long ack) {
        try {
            sendPacket(KIND_ACK, 0, 0, ack, (byte) 0, new byte[0]);
        } catch (IOException ignored) {
            // best effort
        }
    }

    private void tcpSendLoop() {
        while (running.get()) {
            TcpItem item;
            try {
                item = tcpQueue.poll(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                return;
            }
            if (item == null) {
                continue;
            }
            if (!active.get()) {
                callbacks.sendRelayTcp(item.type, item.session, item.payload);
                continue;
            }
            List<byte[]> chunks = split(item);
            boolean ok = true;
            for (byte[] chunk : chunks) {
                long seq = tcpSeq.getAndIncrement();
                boolean acked = false;
                for (int attempt = 0; attempt < 6; attempt++) {
                    try {
                        sendPacket(KIND_TCP, item.session, seq, 0, item.type, chunk);
                    } catch (IOException e) {
                        ok = false;
                        break;
                    }
                    long deadline = System.currentTimeMillis() + 450;
                    synchronized (ackLock) {
                        while (tcpAck.get() < seq && System.currentTimeMillis() < deadline) {
                            try {
                                ackLock.wait(Math.max(1, deadline - System.currentTimeMillis()));
                            } catch (InterruptedException e) {
                                return;
                            }
                        }
                    }
                    if (tcpAck.get() >= seq) {
                        acked = true;
                        break;
                    }
                }
                if (!acked) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                // Count data only once, after the reliable frame is acknowledged.
                if (item.type == Frame.TCP_DATA) {
                    recordSent(item.payload.length);
                }
            } else {
                deactivate("TCP 直连超时");
                callbacks.sendRelayTcp(item.type, item.session, item.payload);
            }
        }
    }

    private List<byte[]> split(TcpItem item) {
        List<byte[]> chunks = new ArrayList<byte[]>();
        if (item.type != Frame.TCP_DATA || item.payload.length <= TCP_CHUNK) {
            chunks.add(item.payload);
            return chunks;
        }
        int offset = 0;
        while (offset < item.payload.length) {
            int count = Math.min(TCP_CHUNK, item.payload.length - offset);
            byte[] chunk = new byte[count];
            System.arraycopy(item.payload, offset, chunk, 0, count);
            chunks.add(chunk);
            offset += count;
        }
        return chunks;
    }

    private synchronized void sendPacket(int kind, int session, long seq, long ack,
                                         byte frameType, byte[] payload) throws IOException {
        ByteArrayOutputStream plainBytes = new ByteArrayOutputStream();
        DataOutputStream plain = new DataOutputStream(plainBytes);
        plain.writeInt(session);
        plain.writeLong(seq);
        plain.writeLong(ack);
        plain.writeByte(frameType);
        plain.writeInt(payload.length);
        plain.write(payload);
        plain.flush();

        byte[] nonce = new byte[12];
        System.arraycopy(noncePrefix, 0, nonce, 0, 4);
        long counter = sendNonce++;
        for (int i = 0; i < 8; i++) {
            nonce[11 - i] = (byte) (counter >>> (i * 8));
        }
        byte[] sealed;
        try {
            encryptCipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            sealed = encryptCipher.doFinal(plainBytes.toByteArray());
        } catch (GeneralSecurityException e) {
            throw new IOException("P2P 加密失败", e);
        }
        ByteArrayOutputStream packetBytes = new ByteArrayOutputStream();
        packetBytes.write(MAGIC);
        packetBytes.write(kind);
        packetBytes.write(nonce);
        packetBytes.write(sealed);
        byte[] packet = packetBytes.toByteArray();
        if (packet.length > MAX_DATAGRAM) {
            throw new IOException("P2P packet too large");
        }
        InetSocketAddress destination = peerAddress;
        if (destination == null) {
            throw new IOException("P2P peer not ready");
        }
        socket.send(new DatagramPacket(packet, packet.length, destination));
    }

    private void deactivate(String reason) {
        if (active.compareAndSet(true, false)) {
            diagnose(reason);
            log(LogLevel.WARN, reason + "，已回退中继");
        }
    }

    private void diagnose(String trigger) {
        if (!diagnosisLogged.compareAndSet(false, true)) {
            return;
        }
        long candidates = peerCandidateMessages.get();
        long sent = probesSent.get();
        long requests = probeRequestsReceived.get();
        long replies = probeRepliesReceived.get();
        long encrypted = encryptedReceived.get();
        String cause;
        if (candidates == 0) {
            cause = "未收到对端候选：对端可能未开启 P2P，或中继没有转发候选帧";
        } else if (sent == 0) {
            cause = "已收到候选但没有有效目标，未发出探测";
        } else if (requests == 0 && replies == 0) {
            cause = "已发 " + sent + " 个探测，但 0 个入站探测/回应：Windows 防火墙或运营商 CGNAT 可能拦截 UDP";
        } else if (requests == 0) {
            cause = "只收到探测回应，未收到对端主动探测：可能存在单向 NAT";
        } else if (encrypted == 0) {
            cause = "收到探测但没有加密包：密钥不一致或加密 UDP 被拦截";
        } else {
            cause = "已收到加密包但直连不稳定：链路质量差或心跳超时";
        }
        String detail = "对端候选信息=" + candidates
                + "，本端公网候选=" + (publicCandidate ? "有" : "无")
                + "，已发探测=" + sent
                + "，收到对方探测=" + requests
                + "，收到探测回应=" + replies
                + "，收到加密包=" + encrypted;
        log(LogLevel.WARN, "P2P 诊断（" + trigger + "）：" + cause + "；" + detail + "；继续使用中继");
    }

    private void log(LogLevel level, String message) {
        callbacks.log(level, message);
        String line = "[P2P] " + level.name() + " " + message;
        if (level == LogLevel.WARN || level == LogLevel.ERROR) {
            System.err.println(line);
        } else {
            System.out.println(line);
        }
    }

    private void recordSent(int bytes) {
        if (clientSide) {
            callbacks.recordUp(bytes);
        } else {
            callbacks.recordDown(bytes);
        }
    }

    private void recordReceived(int bytes) {
        if (clientSide) {
            callbacks.recordDown(bytes);
        } else {
            callbacks.recordUp(bytes);
        }
    }

    private void addCandidate(String host, String port) {
        if (host == null || host.isEmpty() || port == null || port.isEmpty()) {
            return;
        }
        try {
            InetAddress address = InetAddress.getByName(host);
            int value = Integer.parseInt(port);
            if (value < 1 || value > 65535) {
                return;
            }
            InetSocketAddress endpoint = new InetSocketAddress(address, value);
            if (!peerCandidates.contains(endpoint)) {
                peerCandidates.add(endpoint);
            }
        } catch (Exception ignored) {
            // skip bad candidate
        }
    }

    private InetSocketAddress discoverStun() {
        String[] servers = {"stun.l.google.com:19302", "stun1.l.google.com:19302"};
        for (String server : servers) {
            try {
                String[] parts = server.split(":");
                InetAddress address = InetAddress.getByName(parts[0]);
                int port = Integer.parseInt(parts[1]);
                byte[] transaction = new byte[12];
                random.nextBytes(transaction);
                byte[] request = new byte[20];
                request[0] = 0;
                request[1] = 1;
                request[4] = 0x21;
                request[5] = 0x12;
                request[6] = (byte) 0xA4;
                request[7] = 0x42;
                System.arraycopy(transaction, 0, request, 8, 12);
                socket.setSoTimeout(1200);
                socket.send(new DatagramPacket(request, request.length, address, port));
                byte[] buffer = new byte[1024];
                DatagramPacket response = new DatagramPacket(buffer, buffer.length);
                socket.receive(response);
                socket.setSoTimeout(0);
                InetSocketAddress mapped = parseStun(response.getData(), response.getLength());
                if (mapped != null) {
                    socket.setSoTimeout(0);
                    return mapped;
                }
            } catch (Exception ignored) {
                // try next STUN server
            }
        }
        try {
            socket.setSoTimeout(0);
        } catch (Exception ignored) {
            // best effort
        }
        return null;
    }

    private InetSocketAddress parseStun(byte[] data, int length) {
        if (length < 20 || (data[0] & 0xFF) != 0x01 || (data[1] & 0xFF) != 0x01) {
            return null;
        }
        int position = 20;
        while (position + 4 <= length) {
            int type = ((data[position] & 0xFF) << 8) | (data[position + 1] & 0xFF);
            int size = ((data[position + 2] & 0xFF) << 8) | (data[position + 3] & 0xFF);
            position += 4;
            if (position + size > length) {
                return null;
            }
            if ((type == 0x0020 || type == 0x0001) && size >= 8) {
                int family = data[position + 1] & 0xFF;
                int port = ((data[position + 2] & 0xFF) << 8) | (data[position + 3] & 0xFF);
                if (type == 0x0020) {
                    port ^= 0x2112;
                }
                byte[] ip = new byte[4];
                for (int i = 0; i < 4; i++) {
                    ip[i] = (byte) (data[position + 4 + i] ^ (type == 0x0020 ? new byte[]{
                            0x21, 0x12, (byte) 0xA4, 0x42}[i] : 0));
                }
                if (family == 0x01) {
                    try {
                        return new InetSocketAddress(InetAddress.getByAddress(ip), port);
                    } catch (Exception ignored) {
                        return null;
                    }
                }
            }
            position += size;
            if ((size & 3) != 0) {
                position += 4 - (size & 3);
            }
        }
        return null;
    }

    private String localIpv4() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            for (NetworkInterface network : Collections.list(interfaces)) {
                if (!network.isUp() || network.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address.getAddress().length == 4 && !address.isLoopbackAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "127.0.0.1";
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        int result = 0;
        for (int i = 0; i < a.length; i++) {
            result |= a[i] ^ b[i];
        }
        return result == 0;
    }

    private static String hex(byte[] data) {
        StringBuilder builder = new StringBuilder();
        for (byte value : data) {
            builder.append(String.format("%02x", value & 0xFF));
        }
        return builder.toString();
    }

    private static byte[] unhex(String text) {
        if (text == null || (text.length() & 1) != 0) {
            return null;
        }
        byte[] data = new byte[text.length() / 2];
        for (int i = 0; i < data.length; i++) {
            int high = Character.digit(text.charAt(i * 2), 16);
            int low = Character.digit(text.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0) {
                return null;
            }
            data[i] = (byte) ((high << 4) | low);
        }
        return data;
    }

    private static String message(Throwable error) {
        String text = error == null ? "" : error.getMessage();
        return text == null || text.isEmpty() ? "P2P 错误" : text;
    }

    private static Thread thread(String name, Runnable runnable) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    private static void join(Thread thread) {
        if (thread == null || thread == Thread.currentThread()) {
            return;
        }
        try {
            thread.join(600);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class TcpItem {
        final byte type;
        final int session;
        final byte[] payload;

        TcpItem(byte type, int session, byte[] payload) {
            this.type = type;
            this.session = session;
            this.payload = payload;
        }
    }
}
