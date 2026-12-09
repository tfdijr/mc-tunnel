package io.udp2tcp.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local demo endpoint: an echo service on UDP 19132 behind a tunnel on TCP 9000. */
public final class DemoServer {
    public static void main(String[] args) throws Exception {
        int udpPort = args.length > 0 ? Integer.parseInt(args[0]) : 19132;
        int tcpPort = args.length > 1 ? Integer.parseInt(args[1]) : 9000;
        String secret = args.length > 2 ? args[2] : "";

        DatagramSocket echo = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), udpPort));
        AtomicBoolean running = new AtomicBoolean(true);
        Thread echoThread = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] buffer = new byte[65_535];
                while (running.get()) {
                    try {
                        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                        echo.receive(packet);
                        byte[] reply = new byte[packet.getLength()];
                        System.arraycopy(packet.getData(), 0, reply, 0, reply.length);
                        echo.send(new DatagramPacket(reply, reply.length, packet.getAddress(), packet.getPort()));
                    } catch (Exception e) {
                        if (running.get()) {
                            e.printStackTrace();
                        }
                        return;
                    }
                }
            }
        }, "demo-echo");
        echoThread.setDaemon(true);
        echoThread.start();

        TunnelEngine server = new TunnelEngine(TunnelConfig.server(
                "0.0.0.0", tcpPort, "127.0.0.1", udpPort, secret), new TunnelListener() {
            @Override
            public void onStateChanged(TunnelState state, String message) {
                System.out.println("STATE " + state + " " + message);
            }

            @Override
            public void onLog(LogLevel level, String message) {
                System.out.println(level + " " + message);
            }
        });
        server.start();
        System.out.println("DEMO READY udp=" + udpPort + " tcp=" + tcpPort);
        Thread.sleep(30 * 60 * 1000L);
        server.stop();
        running.set(false);
        echo.close();
    }
}
