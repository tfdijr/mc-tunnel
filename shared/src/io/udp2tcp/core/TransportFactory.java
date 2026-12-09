package io.udp2tcp.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Detects raw tunnel connections and HTTP/WebSocket upgrades on one port. */
final class TransportFactory {
    private TransportFactory() {
    }

    static Transport acceptServer(Socket socket) throws IOException {
        PushbackInputStream in = new PushbackInputStream(socket.getInputStream(), 4);
        byte[] first = new byte[4];
        int offset = 0;
        while (offset < 4) {
            int count = in.read(first, offset, 4 - offset);
            if (count < 0) {
                throw new IOException("连接在发送协议头前关闭");
            }
            offset += count;
        }
        boolean http = first[0] == 'G' && first[1] == 'E' && first[2] == 'T' && first[3] == ' ';
        if (!http) {
            in.unread(first, 0, 4);
            return SocketTransport.accepted(socket, in);
        }

        String rest = HttpHead.readLine(in);
        if (rest == null) {
            throw new IOException("HTTP 请求不完整");
        }
        HttpHead head = HttpHead.read(in, "GET " + rest);
        if (head.isWebSocketUpgrade()) {
            return WebSocketTransport.accept(socket, in, head);
        }

        byte[] body = "MC Tunnel is running.\nUse a WebSocket upgrade on /tunnel, or raw TCP.\n"
                .getBytes(StandardCharsets.UTF_8);
        String response = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(response.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
        try {
            socket.close();
        } catch (IOException ignored) {
            // best effort
        }
        return null;
    }
}
