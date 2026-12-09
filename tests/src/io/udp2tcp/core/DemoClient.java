package io.udp2tcp.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Sends a few Minecraft-sized datagrams through a running client endpoint. */
public final class DemoClient {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 19133;
        DatagramSocket socket = new DatagramSocket();
        socket.setSoTimeout(3000);
        InetSocketAddress target = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
        for (int i = 0; i < 12; i++) {
            byte[] payload = ("minecraft-ping-" + i + "-" + repeat("x", 120)).getBytes(StandardCharsets.UTF_8);
            socket.send(new DatagramPacket(payload, payload.length, target));
            byte[] buffer = new byte[2048];
            DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
            socket.receive(reply);
            String text = new String(reply.getData(), 0, reply.getLength(), StandardCharsets.UTF_8);
            System.out.println("reply " + i + " len=" + reply.getLength() + " " + text.substring(0, 24));
            Thread.sleep(80);
        }
        socket.close();
        System.out.println("DEMO TRAFFIC DONE");
    }

    private static String repeat(String text, int count) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < count; i++) {
            builder.append(text);
        }
        return builder.toString();
    }
}
