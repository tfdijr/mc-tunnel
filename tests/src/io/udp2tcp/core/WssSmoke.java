package io.udp2tcp.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Manual smoke test for a Cloudflare WSS public hostname. */
public final class WssSmoke {
    public static void main(String[] args) throws Exception {
        String host = args[0];
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 443;
        int localPort = args.length > 2 ? Integer.parseInt(args[2]) : 19134;
        String secret = args.length > 3 ? args[3] : "";
        TunnelEngine client = new TunnelEngine(new TunnelConfig(TunnelMode.CLIENT,
                "127.0.0.1", localPort, host, port, "", 0, secret,
                TunnelConfig.DEFAULT_CONNECT_TIMEOUT_MS, TunnelConfig.DEFAULT_SESSION_IDLE_MS,
                TunnelConfig.DEFAULT_MAX_SESSIONS, TunnelTransport.WSS, "/tunnel"),
                new TunnelListener() {
                    @Override
                    public void onStateChanged(TunnelState state, String message) {
                        System.out.println("STATE " + state + " " + message);
                    }

                    @Override
                    public void onLog(LogLevel level, String message) {
                        System.out.println(level + " " + message);
                    }
                });
        client.start();
        long deadline = System.currentTimeMillis() + 45000;
        while (client.state() != TunnelState.CONNECTED && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        if (client.state() != TunnelState.CONNECTED) {
            System.out.println("NOT CONNECTED: " + client.stateMessage());
            client.stop();
            System.exit(1);
        }
        DatagramSocket socket = new DatagramSocket();
        socket.setSoTimeout(5000);
        byte[] payload = "cloudflare-wss-smoke".getBytes(StandardCharsets.UTF_8);
        socket.send(new DatagramPacket(payload, payload.length,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort)));
        byte[] buffer = new byte[2048];
        DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
        socket.receive(reply);
        System.out.println("WSS ECHO OK: " + new String(buffer, 0, reply.getLength(), StandardCharsets.UTF_8));
        socket.close();
        client.stop();
        System.out.println("WSS SMOKE PASSED");
    }
}
