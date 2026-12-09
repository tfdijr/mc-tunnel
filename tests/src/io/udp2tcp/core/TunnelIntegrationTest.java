package io.udp2tcp.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Small dependency-free integration test. Run with:
 * java -cp ... io.udp2tcp.core.TunnelIntegrationTest
 */
public final class TunnelIntegrationTest {
    public static void main(String[] args) throws Exception {
        runRoundTrip(false, "", TunnelTransport.TCP);
        runRoundTrip(true, "correct horse battery staple", TunnelTransport.TCP);
        runRoundTrip(false, "", TunnelTransport.WS);
        runRoundTrip(true, "correct horse battery staple", TunnelTransport.WS);
        runAuthFailure();
        runHttpHealthCheck();
        System.out.println("ALL TESTS PASSED");
    }

    private static void runRoundTrip(boolean encrypted, String secret, TunnelTransport transport) throws Exception {
        System.out.println("== round trip, encrypted=" + encrypted + " transport=" + transport + " ==");
        System.out.flush();
        EchoServer echo = new EchoServer();
        echo.start();
        trace("echo on " + echo.port());
        int tcpPort = freePort();
        int udpPort = freePort();
        trace("ports tcp=" + tcpPort + " udp=" + udpPort);
        TestListener serverLog = new TestListener();
        TestListener clientLog = new TestListener();

        TunnelEngine server = new TunnelEngine(TunnelConfig.server(
                "127.0.0.1", tcpPort, "127.0.0.1", echo.port(), secret), serverLog);
        TunnelEngine client = new TunnelEngine(new TunnelConfig(TunnelMode.CLIENT,
                "127.0.0.1", udpPort, "127.0.0.1", tcpPort, "", 0,
                secret, TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                TunnelConfig.DEFAULT_SESSION_IDLE_MS, TunnelConfig.DEFAULT_MAX_SESSIONS,
                transport, "/tunnel"), clientLog);
        try {
            server.start();
            trace("server started state=" + server.state());
            client.start();
            trace("client started state=" + client.state());
            waitFor(client, TunnelState.CONNECTED, 6000);
            trace("client connected");

            DatagramSocket a = new DatagramSocket();
            DatagramSocket b = new DatagramSocket();
            a.setSoTimeout(4000);
            b.setSoTimeout(4000);
            InetSocketAddress tunnel = new InetSocketAddress(InetAddress.getLoopbackAddress(), udpPort);

            byte[] small = "hello-udp-over-tcp".getBytes(StandardCharsets.UTF_8);
            assertEcho(a, tunnel, small);
            trace("small echo ok");
            byte[] medium = new byte[1200];
            for (int i = 0; i < medium.length; i++) {
                medium[i] = (byte) (i * 31);
            }
            assertEcho(a, tunnel, medium);
            byte[] large = new byte[60_000];
            for (int i = 0; i < large.length; i++) {
                large[i] = (byte) (i * 7 + 3);
            }
            assertEcho(a, tunnel, large);
            trace("large echo ok");

            byte[] fromB = "second-local-peer".getBytes(StandardCharsets.UTF_8);
            assertEcho(b, tunnel, fromB);
            assertEcho(a, tunnel, "a-still-works".getBytes(StandardCharsets.UTF_8));

            Thread.sleep(300);
            TunnelStats stats = client.snapshot();
            check(stats.packetsUp >= 5, "client packetsUp=" + stats.packetsUp);
            check(stats.packetsDown >= 5, "client packetsDown=" + stats.packetsDown);
            check(stats.sessions >= 2, "client sessions=" + stats.sessions);
            check(stats.bytesUp >= small.length + medium.length + large.length, "client bytesUp=" + stats.bytesUp);
            check(server.snapshot().packetsUp >= 5, "server packetsUp");
            check(server.snapshot().clients == 1, "server clients=" + server.snapshot().clients);
            check(serverLog.has("UDP 会话"), "server session log");
            check(clientLog.has(encrypted ? "AES-256-GCM" : "未加密"), "encryption log");
            a.close();
            b.close();
            System.out.println("round trip ok: up=" + stats.bytesUp + " down=" + stats.bytesDown
                    + " sessions=" + stats.sessions);
        } finally {
            trace("stopping client");
            client.stop();
            trace("client stopped");
            server.stop();
            trace("server stopped");
            echo.stop();
            trace("echo stopped");
        }
    }

    private static void runHttpHealthCheck() throws Exception {
        System.out.println("== HTTP health check ==");
        int tcpPort = freePort();
        TestListener serverLog = new TestListener();
        TunnelEngine server = new TunnelEngine(TunnelConfig.server(
                "127.0.0.1", tcpPort, "127.0.0.1", 19132, ""), serverLog);
        try {
            server.start();
            java.net.Socket socket = new java.net.Socket("127.0.0.1", tcpPort);
            socket.setSoTimeout(3000);
            java.io.OutputStream out = socket.getOutputStream();
            String request = "GET / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n";
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            byte[] buffer = new byte[1024];
            int read = socket.getInputStream().read(buffer);
            String response = new String(buffer, 0, Math.max(0, read), StandardCharsets.UTF_8);
            check(response.startsWith("HTTP/1.1 200"), "health response: " + response);
            socket.close();
            System.out.println("health check ok");
        } finally {
            server.stop();
        }
    }

    private static void runAuthFailure() throws Exception {
        System.out.println("== authentication failure ==");
        EchoServer echo = new EchoServer();
        echo.start();
        int tcpPort = freePort();
        int udpPort = freePort();
        TestListener serverLog = new TestListener();
        TestListener clientLog = new TestListener();
        TunnelEngine server = new TunnelEngine(TunnelConfig.server(
                "127.0.0.1", tcpPort, "127.0.0.1", echo.port(), "right-secret"), serverLog);
        TunnelEngine client = new TunnelEngine(TunnelConfig.client(
                "127.0.0.1", udpPort, "127.0.0.1", tcpPort, "wrong-secret"), clientLog);
        try {
            server.start();
            client.start();
            Thread.sleep(1500);
            check(client.snapshot().packetsDown == 0, "client should not receive data");
            check(clientLog.has("认证失败") || clientLog.has("密钥"), "client auth error log");
            System.out.println("auth failure handled: " + client.stateMessage());
        } finally {
            client.stop();
            server.stop();
            echo.stop();
        }
    }

    private static void assertEcho(DatagramSocket socket, InetSocketAddress tunnel, byte[] payload) throws Exception {
        DatagramPacket send = new DatagramPacket(payload, payload.length, tunnel);
        socket.send(send);
        byte[] buffer = new byte[65_535];
        DatagramPacket received = new DatagramPacket(buffer, buffer.length);
        try {
            socket.receive(received);
        } catch (SocketTimeoutException e) {
            throw new AssertionError("timed out waiting for " + payload.length + " byte echo");
        }
        check(received.getLength() == payload.length, "length mismatch: " + received.getLength());
        for (int i = 0; i < payload.length; i++) {
            if (buffer[i] != payload[i]) {
                throw new AssertionError("payload mismatch at byte " + i);
            }
        }
    }

    private static void waitFor(TunnelEngine engine, TunnelState state, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (engine.state() == state) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("engine did not reach " + state + ", current=" + engine.state()
                + " message=" + engine.stateMessage());
    }

    private static int freePort() throws Exception {
        DatagramSocket socket = new DatagramSocket(0);
        int port = socket.getLocalPort();
        socket.close();
        return port;
    }

    private static void trace(String message) {
        System.out.println("[trace] " + message);
        System.out.flush();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class EchoServer {
        private final DatagramSocket socket;
        private final AtomicBoolean running = new AtomicBoolean(true);
        private Thread thread;

        EchoServer() throws Exception {
            socket = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        }

        int port() {
            return socket.getLocalPort();
        }

        void start() {
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buffer = new byte[65_535];
                    while (running.get()) {
                        try {
                            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                            socket.receive(packet);
                            byte[] data = new byte[packet.getLength()];
                            System.arraycopy(packet.getData(), 0, data, 0, packet.getLength());
                            socket.send(new DatagramPacket(data, data.length,
                                    packet.getAddress(), packet.getPort()));
                        } catch (Exception e) {
                            if (running.get()) {
                                e.printStackTrace();
                            }
                            break;
                        }
                    }
                }
            }, "echo-server");
            thread.setDaemon(true);
            thread.start();
        }

        void stop() {
            running.set(false);
            socket.close();
            try {
                thread.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final class TestListener implements TunnelListener {
        private final List<String> logs = new ArrayList<String>();
        private final CountDownLatch connected = new CountDownLatch(1);

        @Override
        public synchronized void onStateChanged(TunnelState state, String message) {
            logs.add("STATE " + state + " " + message);
            if (state == TunnelState.CONNECTED) {
                connected.countDown();
            }
        }

        @Override
        public synchronized void onLog(LogLevel level, String message) {
            logs.add(level + " " + message);
        }

        synchronized boolean has(String text) {
            for (String log : logs) {
                if (log.contains(text)) {
                    return true;
                }
            }
            return false;
        }
    }
}
