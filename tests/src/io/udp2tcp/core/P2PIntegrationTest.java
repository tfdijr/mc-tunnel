package io.udp2tcp.core;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local loopback check for the optional direct UDP/TCP path. */
public final class P2PIntegrationTest {
    public static void main(String[] args) throws Exception {
        EchoServer echo = new EchoServer();
        echo.start();
        final int tunnelPort = freePort();
        final int localPort = freePort();
        final TestListener serverLog = new TestListener("server");
        final TestListener clientLog = new TestListener("client");
        TunnelConfig serverConfig = new TunnelConfig(TunnelMode.SERVER,
                "127.0.0.1", tunnelPort, "", 0,
                "127.0.0.1", echo.port(), "p2p-secret",
                TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                TunnelConfig.DEFAULT_MAX_SESSIONS,
                TunnelTransport.TCP, "/tunnel", true, true);
        TunnelConfig clientConfig = new TunnelConfig(TunnelMode.CLIENT,
                "127.0.0.1", localPort, "127.0.0.1", tunnelPort,
                "", 0, "p2p-secret",
                TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                TunnelConfig.DEFAULT_MAX_SESSIONS,
                TunnelTransport.TCP, "/tunnel", true, true);
        TunnelEngine server = new TunnelEngine(serverConfig, serverLog);
        TunnelEngine client = new TunnelEngine(clientConfig, clientLog);
        try {
            server.start();
            client.start();
            waitConnected(client);
            long deadline = System.currentTimeMillis() + 15_000;
            while (System.currentTimeMillis() < deadline) {
                if (clientLog.has("P2P 直连已建立") || clientLog.has("P2P 直连已确认")) {
                    break;
                }
                Thread.sleep(50);
            }
            if (!clientLog.has("P2P 直连已建立") && !clientLog.has("P2P 直连已确认")) {
                throw new AssertionError("P2P did not activate: " + clientLog.text());
            }

            DatagramSocket udp = new DatagramSocket();
            udp.setSoTimeout(1200);
            byte[] payload = "p2p-udp".getBytes(StandardCharsets.UTF_8);
            byte[] buffer = new byte[2048];
            DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
            boolean echoed = false;
            for (int attempt = 0; attempt < 5 && !echoed; attempt++) {
                udp.send(new DatagramPacket(payload, payload.length,
                        InetAddress.getLoopbackAddress(), localPort));
                try {
                    udp.receive(reply);
                    echoed = true;
                } catch (SocketTimeoutException ignored) {
                    // UDP is lossy; retry during path warm-up.
                }
            }
            if (!echoed) {
                throw new AssertionError("P2P UDP timed out");
            }
            String text = new String(buffer, 0, reply.getLength(), StandardCharsets.UTF_8);
            if (!"p2p-udp".equals(text)) {
                throw new AssertionError("P2P UDP mismatch: " + text);
            }
            udp.close();

            Socket tcp = new Socket("127.0.0.1", localPort);
            tcp.setSoTimeout(5000);
            byte[] tcpPayload = new byte[20_000];
            for (int i = 0; i < tcpPayload.length; i++) {
                tcpPayload[i] = (byte) (i * 3 + 1);
            }
            OutputStream out = tcp.getOutputStream();
            out.write(tcpPayload);
            out.flush();
            InputStream in = tcp.getInputStream();
            byte[] received = new byte[tcpPayload.length];
            int offset = 0;
            while (offset < received.length) {
                int count = in.read(received, offset, received.length - offset);
                if (count < 0) {
                    throw new AssertionError("P2P TCP closed early");
                }
                offset += count;
            }
            for (int i = 0; i < tcpPayload.length; i++) {
                if (received[i] != tcpPayload[i]) {
                    throw new AssertionError("P2P TCP mismatch at " + i);
                }
            }
            tcp.close();
            Thread.sleep(300);
            TunnelStats stats = client.snapshot();
            if (stats.bytesUp == 0 || stats.bytesDown == 0) {
                throw new AssertionError("P2P stats not counted");
            }
            System.out.println("P2P TCP/UDP PASSED");
        } finally {
            client.stop();
            server.stop();
            echo.stop();
        }
    }

    private static void waitConnected(TunnelEngine engine) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            if (engine.state() == TunnelState.CONNECTED) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("not connected: " + engine.stateMessage());
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static final class EchoServer {
        private final DatagramSocket udp;
        private final ServerSocket tcp;
        private final AtomicBoolean running = new AtomicBoolean(true);

        EchoServer() throws Exception {
            tcp = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            udp = new DatagramSocket(new java.net.InetSocketAddress(
                    InetAddress.getLoopbackAddress(), tcp.getLocalPort()));
        }

        int port() {
            return tcp.getLocalPort();
        }

        void start() {
            Thread udpThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buffer = new byte[65_535];
                    while (running.get()) {
                        try {
                            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                            udp.receive(packet);
                            byte[] data = new byte[packet.getLength()];
                            System.arraycopy(packet.getData(), 0, data, 0, data.length);
                            udp.send(new DatagramPacket(data, data.length,
                                    packet.getAddress(), packet.getPort()));
                        } catch (Exception e) {
                            return;
                        }
                    }
                }
            }, "p2p-udp-echo");
            udpThread.setDaemon(true);
            udpThread.start();
            Thread tcpThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (running.get()) {
                        try {
                            final Socket socket = tcp.accept();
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
                                        // closed
                                    } finally {
                                        try {
                                            socket.close();
                                        } catch (Exception ignored) {
                                            // best effort
                                        }
                                    }
                                }
                            });
                            worker.setDaemon(true);
                            worker.start();
                        } catch (Exception e) {
                            return;
                        }
                    }
                }
            }, "p2p-tcp-echo");
            tcpThread.setDaemon(true);
            tcpThread.start();
        }

        void stop() {
            running.set(false);
            udp.close();
            try {
                tcp.close();
            } catch (Exception ignored) {
                // best effort
            }
        }
    }

    private static final class TestListener implements TunnelListener {
        private final String name;
        private final StringBuilder logs = new StringBuilder();

        TestListener(String name) {
            this.name = name;
        }

        @Override
        public synchronized void onStateChanged(TunnelState state, String message) {
            logs.append(name).append(" STATE ").append(state).append(' ').append(message).append('\n');
        }

        @Override
        public synchronized void onLog(LogLevel level, String message) {
            logs.append(name).append(' ').append(level).append(' ').append(message).append('\n');
        }

        synchronized boolean has(String text) {
            return logs.indexOf(text) >= 0;
        }

        synchronized String text() {
            return logs.toString();
        }
    }
}
