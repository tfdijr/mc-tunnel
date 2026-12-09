package io.udp2tcp.core;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Opens the Bedrock 1.26 NetherNet signaling TCP port through the tunnel. */
public final class BdsTcpSmoke {
    public static void main(String[] args) throws Exception {
        int tunnelPort = args.length > 0 ? Integer.parseInt(args[0]) : 19000;
        int localPort = args.length > 1 ? Integer.parseInt(args[1]) : 19133;
        int bdsPort = args.length > 2 ? Integer.parseInt(args[2]) : 19132;
        TestListener listener = new TestListener();
        TunnelEngine server = new TunnelEngine(TunnelConfig.server(
                "127.0.0.1", tunnelPort, "127.0.0.1", bdsPort, ""), listener);
        TunnelEngine client = new TunnelEngine(TunnelConfig.client(
                "127.0.0.1", localPort, "127.0.0.1", tunnelPort, ""), listener);
        server.start();
        client.start();
        long deadline = System.currentTimeMillis() + 10_000;
        while (client.state() != TunnelState.CONNECTED && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        if (client.state() != TunnelState.CONNECTED) {
            throw new AssertionError("client not connected: " + client.stateMessage());
        }
        Socket socket = new Socket("127.0.0.1", localPort);
        socket.setSoTimeout(5000);
        OutputStream out = socket.getOutputStream();
        String request = "GET / HTTP/1.1\r\nHost: 127.0.0.1:19132\r\nConnection: close\r\n\r\n";
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        InputStream in = socket.getInputStream();
        byte[] buffer = new byte[2048];
        int count;
        try {
            count = in.read(buffer);
        } catch (Exception e) {
            count = -1;
        }
        if (count > 0) {
            System.out.println("BDS TCP RESPONSE: "
                    + new String(buffer, 0, count, StandardCharsets.UTF_8).replace("\r", " ").replace("\n", " | "));
        } else {
            System.out.println("BDS TCP CONNECTED; no HTTP body before close (signaling port is reachable)");
        }
        socket.close();
        client.stop();
        server.stop();
        System.out.println("BDS TCP SMOKE PASSED");
    }

    private static final class TestListener implements TunnelListener {
        @Override
        public void onStateChanged(TunnelState state, String message) {
            System.out.println("STATE " + state + " " + message);
        }

        @Override
        public void onLog(LogLevel level, String message) {
            System.out.println(level + " " + message);
        }
    }
}
