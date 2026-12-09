package io.udp2tcp.core;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Verifies the TCP side of the tunnel, which carries Bedrock NetherNet signaling. */
public final class TcpTunnelTest {
    public static void main(String[] args) throws Exception {
        run(TunnelTransport.TCP, false);
        run(TunnelTransport.WS, true);
        System.out.println("TCP TESTS PASSED");
    }

    private static void run(TunnelTransport transport, boolean encrypted) throws Exception {
        System.out.println("== TCP transport=" + transport + " encrypted=" + encrypted + " ==");
        TcpEcho echo = new TcpEcho();
        echo.start();
        int tunnelPort = freePort();
        int localPort = freePort();
        String secret = encrypted ? "tcp-secret" : "";
        TestListener serverLog = new TestListener();
        TestListener clientLog = new TestListener();
        TunnelEngine server = new TunnelEngine(TunnelConfig.server(
                "127.0.0.1", tunnelPort, "127.0.0.1", echo.port(), secret), serverLog);
        TunnelEngine client = new TunnelEngine(new TunnelConfig(TunnelMode.CLIENT,
                "127.0.0.1", localPort, "127.0.0.1", tunnelPort, "", 0, secret,
                TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS, TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                TunnelConfig.DEFAULT_MAX_SESSIONS, transport, "/tunnel"), clientLog);
        try {
            server.start();
            client.start();
            waitConnected(client);
            Socket socket = new Socket("127.0.0.1", localPort);
            socket.setSoTimeout(5000);
            byte[] payload = new byte[40_000];
            for (int i = 0; i < payload.length; i++) {
                payload[i] = (byte) (i * 13 + 7);
            }
            OutputStream out = socket.getOutputStream();
            out.write(payload);
            out.flush();
            InputStream in = socket.getInputStream();
            byte[] received = new byte[payload.length];
            int offset = 0;
            while (offset < received.length) {
                int count = in.read(received, offset, received.length - offset);
                if (count < 0) {
                    throw new AssertionError("TCP echo closed at " + offset);
                }
                offset += count;
            }
            for (int i = 0; i < payload.length; i++) {
                if (payload[i] != received[i]) {
                    throw new AssertionError("TCP payload mismatch at " + i);
                }
            }
            if (client.snapshot().sessions < 1) {
                throw new AssertionError("client did not report a TCP session");
            }
            if (client.snapshot().bytesUp < payload.length) {
                throw new AssertionError("client TCP bytesUp=" + client.snapshot().bytesUp);
            }
            if (client.snapshot().bytesDown < payload.length) {
                throw new AssertionError("client TCP bytesDown=" + client.snapshot().bytesDown);
            }
            if (!clientLog.has("新 TCP 会话")) {
                throw new AssertionError("missing TCP session log");
            }
            socket.close();
            Thread.sleep(200);
            System.out.println("TCP echo ok: " + payload.length + " bytes");
        } finally {
            client.stop();
            server.stop();
            echo.stop();
        }
    }

    private static void waitConnected(TunnelEngine client) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            if (client.state() == TunnelState.CONNECTED) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("client not connected: " + client.stateMessage());
    }

    private static int freePort() throws Exception {
        ServerSocket socket = new ServerSocket(0);
        int port = socket.getLocalPort();
        socket.close();
        return port;
    }

    private static final class TcpEcho {
        private final ServerSocket server;
        private final AtomicBoolean running = new AtomicBoolean(true);
        private Thread thread;

        TcpEcho() throws Exception {
            server = new ServerSocket(0);
        }

        int port() {
            return server.getLocalPort();
        }

        void start() {
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (running.get()) {
                        try {
                            final Socket socket = server.accept();
                            Thread worker = new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        InputStream in = socket.getInputStream();
                                        OutputStream out = socket.getOutputStream();
                                        byte[] buffer = new byte[8192];
                                        int count;
                                        while ((count = in.read(buffer)) >= 0) {
                                            out.write(buffer, 0, count);
                                            out.flush();
                                        }
                                    } catch (Exception ignored) {
                                        // connection closed
                                    } finally {
                                        try {
                                            socket.close();
                                        } catch (Exception ignored) {
                                            // best effort
                                        }
                                    }
                                }
                            }, "tcp-echo-client");
                            worker.setDaemon(true);
                            worker.start();
                        } catch (Exception e) {
                            if (running.get()) {
                                e.printStackTrace();
                            }
                            return;
                        }
                    }
                }
            }, "tcp-echo");
            thread.setDaemon(true);
            thread.start();
        }

        void stop() {
            running.set(false);
            try {
                server.close();
            } catch (Exception ignored) {
                // best effort
            }
        }
    }

    private static final class TestListener implements TunnelListener {
        private final java.util.List<String> logs = new java.util.ArrayList<String>();

        @Override
        public synchronized void onStateChanged(TunnelState state, String message) {
            logs.add("STATE " + state + " " + message);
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
