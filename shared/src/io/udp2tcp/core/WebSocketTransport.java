package io.udp2tcp.core;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * RFC 6455 WebSocket transport carrying the same authenticated tunnel frames.
 *
 * <p>This is the compatibility path for Cloudflare HTTP tunnels: point a
 * Cloudflare public hostname at the Windows server port, then connect from the
 * client with {@code wss://domain/tunnel}. The server auto-detects the HTTP
 * upgrade on the same TCP port as the raw protocol.</p>
 */
final class WebSocketTransport implements Transport {
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_MESSAGE = 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final boolean client;
    private final String description;
    private final Object sendLock = new Object();
    private final FrameInputStream frameInput;
    private final FrameOutputStream frameOutput;
    private volatile boolean closed;

    private WebSocketTransport(Socket socket, InputStream in, OutputStream out,
                               boolean client, String description) {
        this.socket = socket;
        this.in = in;
        this.out = out;
        this.client = client;
        this.description = description;
        this.frameInput = new FrameInputStream();
        this.frameOutput = new FrameOutputStream();
    }

    static WebSocketTransport connect(String host, int port, String path,
                                      boolean tls, int timeoutMs) throws IOException {
        Socket socket = openSocket(host, port, timeoutMs, tls);
        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String requestPath = path == null || path.isEmpty() ? "/tunnel" : path;
            if (!requestPath.startsWith("/")) {
                requestPath = "/" + requestPath;
            }
            byte[] keyBytes = new byte[16];
            RANDOM.nextBytes(keyBytes);
            String key = Base64Codec.encode(keyBytes);
            boolean defaultPort = tls ? port == 443 : port == 80;
            String hostHeader = defaultPort ? host : host + ":" + port;
            String request = "GET " + requestPath + " HTTP/1.1\r\n"
                    + "Host: " + hostHeader + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + key + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "User-Agent: MC-Tunnel/1.0\r\n"
                    + "X-MC-Tunnel: 1\r\n"
                    + (tls ? "Origin: https://" + host + "\r\n" : "Origin: http://" + host + "\r\n")
                    + "\r\n";
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            String statusLine = HttpHead.readLine(in);
            if (statusLine == null) {
                throw new IOException("WebSocket 握手失败：连接被关闭");
            }
            HttpHead head = HttpHead.read(in, statusLine);
            if (head.statusCode() != 101) {
                throw new IOException("WebSocket 握手失败：HTTP " + head.statusCode()
                        + "（请确认 Cloudflare 已开启 WebSocket 转发）");
            }
            String expected = acceptFor(key);
            String actual = head.header("sec-websocket-accept");
            if (actual == null || !actual.trim().equals(expected)) {
                throw new IOException("WebSocket 握手校验失败，代理可能不支持 WebSocket");
            }
            socket.setSoTimeout(0);
            return new WebSocketTransport(socket, in, out, true,
                    (tls ? "WSS " : "WS ") + host + ":" + port + requestPath);
        } catch (IOException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // best effort
            }
            throw e;
        }
    }

    static WebSocketTransport accept(Socket socket, InputStream in, HttpHead head) throws IOException {
        String key = head.header("sec-websocket-key");
        if (key == null) {
            throw new IOException("WebSocket 请求缺少 Sec-WebSocket-Key");
        }
        String response = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + acceptFor(key.trim()) + "\r\n"
                + "\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(response.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        socket.setSoTimeout(0);
        return new WebSocketTransport(socket, in, out, false,
                "WS " + socket.getRemoteSocketAddress());
    }

    private static Socket openSocket(String host, int port, int timeoutMs, boolean tls) throws IOException {
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(host, port), timeoutMs);
        raw.setTcpNoDelay(true);
        raw.setKeepAlive(true);
        if (!tls) {
            raw.setSoTimeout(timeoutMs);
            return raw;
        }
        try {
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) factory.createSocket(raw, host, port, true);
            SSLParameters parameters = ssl.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(parameters);
            ssl.setSoTimeout(timeoutMs);
            ssl.startHandshake();
            ssl.setSoTimeout(timeoutMs);
            return ssl;
        } catch (IOException e) {
            try {
                raw.close();
            } catch (IOException ignored) {
                // best effort
            }
            throw e;
        }
    }

    private static String acceptFor(String key) throws IOException {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest((key + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64Codec.encode(digest);
        } catch (GeneralSecurityException e) {
            throw new IOException("SHA-1 不可用", e);
        }
    }

    @Override
    public InputStream input() {
        return frameInput;
    }

    @Override
    public OutputStream output() {
        return frameOutput;
    }

    @Override
    public void setSoTimeout(int millis) throws IOException {
        socket.setSoTimeout(millis);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            frameOutput.close();
        } catch (IOException ignored) {
            // best effort
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // best effort
        }
    }

    @Override
    public String description() {
        return description;
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        synchronized (sendLock) {
            if (closed && opcode != 8) {
                throw new IOException("WebSocket 已关闭");
            }
            int length = payload.length;
            out.write(0x80 | (opcode & 0x0F));
            int maskBit = client ? 0x80 : 0;
            if (length <= 125) {
                out.write(maskBit | length);
            } else if (length <= 65_535) {
                out.write(maskBit | 126);
                out.write((length >>> 8) & 0xFF);
                out.write(length & 0xFF);
            } else {
                out.write(maskBit | 127);
                for (int i = 7; i >= 0; i--) {
                    out.write((int) (((long) length >>> (i * 8)) & 0xFF));
                }
            }
            if (client) {
                byte[] mask = new byte[4];
                RANDOM.nextBytes(mask);
                out.write(mask);
                for (int i = 0; i < payload.length; i++) {
                    out.write(payload[i] ^ mask[i & 3]);
                }
            } else {
                out.write(payload);
            }
            out.flush();
        }
    }

    private final class FrameOutputStream extends OutputStream {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(8192);
        private boolean outputClosed;

        @Override
        public void write(int value) {
            buffer.write(value);
        }

        @Override
        public void write(byte[] data, int offset, int length) {
            buffer.write(data, offset, length);
        }

        @Override
        public void flush() throws IOException {
            if (buffer.size() > 0) {
                byte[] message = buffer.toByteArray();
                buffer.reset();
                sendFrame(2, message);
            } else {
                out.flush();
            }
        }

        @Override
        public void close() throws IOException {
            if (outputClosed) {
                return;
            }
            outputClosed = true;
            try {
                sendFrame(8, new byte[0]);
            } catch (IOException ignored) {
                // The peer may already be gone.
            }
            buffer.reset();
        }
    }

    private final class FrameInputStream extends InputStream {
        private byte[] current = new byte[0];
        private int position;
        private boolean messageOpen;
        private ByteArrayOutputStream message;

        @Override
        public int read() throws IOException {
            if (!ensure()) {
                return -1;
            }
            return current[position++] & 0xFF;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (!ensure()) {
                return -1;
            }
            int count = Math.min(length, current.length - position);
            System.arraycopy(current, position, target, offset, count);
            position += count;
            return count;
        }

        @Override
        public int available() {
            return current.length - position;
        }

        private boolean ensure() throws IOException {
            if (position < current.length) {
                return true;
            }
            current = nextMessage();
            position = 0;
            return current != null && current.length > 0;
        }

        private byte[] nextMessage() throws IOException {
            while (true) {
                int first = readByte();
                int second = readByte();
                boolean fin = (first & 0x80) != 0;
                int opcode = first & 0x0F;
                boolean masked = (second & 0x80) != 0;
                long length = second & 0x7F;
                if (length == 126) {
                    length = ((long) readByte() << 8) | readByte();
                } else if (length == 127) {
                    length = 0;
                    for (int i = 0; i < 8; i++) {
                        length = (length << 8) | readByte();
                    }
                }
                if (length < 0 || length > MAX_MESSAGE) {
                    throw new IOException("WebSocket 消息过大");
                }
                byte[] mask = null;
                if (masked) {
                    mask = readBytes(4);
                }
                byte[] payload = readBytes((int) length);
                if (mask != null) {
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] ^= mask[i & 3];
                    }
                }
                if (opcode == 8) {
                    try {
                        sendFrame(8, new byte[0]);
                    } catch (IOException ignored) {
                        // best effort
                    }
                    throw new EOFException("WebSocket 已关闭");
                }
                if (opcode == 9) {
                    sendFrame(10, payload);
                    continue;
                }
                if (opcode == 10) {
                    continue;
                }
                if (opcode == 1 || opcode == 2) {
                    message = new ByteArrayOutputStream(Math.max(64, payload.length));
                    message.write(payload);
                    messageOpen = true;
                } else if (opcode == 0) {
                    if (!messageOpen || message == null) {
                        throw new IOException("WebSocket 续帧顺序错误");
                    }
                    message.write(payload);
                } else {
                    throw new IOException("不支持的 WebSocket 操作码 " + opcode);
                }
                if (fin) {
                    byte[] complete = message.toByteArray();
                    message = null;
                    messageOpen = false;
                    if (complete.length > 0) {
                        return complete;
                    }
                }
            }
        }

        private int readByte() throws IOException {
            int value = in.read();
            if (value < 0) {
                throw new EOFException("WebSocket 连接已关闭");
            }
            return value;
        }

        private byte[] readBytes(int length) throws IOException {
            byte[] data = new byte[length];
            int offset = 0;
            while (offset < length) {
                int count = in.read(data, offset, length - offset);
                if (count < 0) {
                    throw new EOFException("WebSocket 连接已关闭");
                }
                offset += count;
            }
            return data;
        }
    }
}
