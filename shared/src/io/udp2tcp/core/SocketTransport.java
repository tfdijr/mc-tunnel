package io.udp2tcp.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Plain TCP or TLS byte-stream transport. */
final class SocketTransport implements Transport {
    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final String description;

    private SocketTransport(Socket socket, InputStream in, OutputStream out, String description) {
        this.socket = socket;
        this.in = in;
        this.out = out;
        this.description = description;
    }

    static SocketTransport connectPlain(String host, int port, int timeoutMs) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), timeoutMs);
        socket.setTcpNoDelay(true);
        socket.setKeepAlive(true);
        return new SocketTransport(socket, socket.getInputStream(), socket.getOutputStream(),
                "TCP " + host + ":" + port);
    }

    static SocketTransport connectTls(String host, int port, int timeoutMs) throws IOException {
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(host, port), timeoutMs);
            raw.setTcpNoDelay(true);
            raw.setKeepAlive(true);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) factory.createSocket(raw, host, port, true);
            SSLParameters parameters = ssl.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(parameters);
            ssl.setSoTimeout(timeoutMs);
            ssl.startHandshake();
            ssl.setSoTimeout(0);
            return new SocketTransport(ssl, ssl.getInputStream(), ssl.getOutputStream(),
                    "TLS " + host + ":" + port);
        } catch (IOException e) {
            try {
                raw.close();
            } catch (IOException ignored) {
                // best effort
            }
            throw e;
        }
    }

    static SocketTransport accepted(Socket socket) throws IOException {
        return new SocketTransport(socket, socket.getInputStream(), socket.getOutputStream(),
                "TCP " + socket.getRemoteSocketAddress());
    }

    static SocketTransport accepted(Socket socket, InputStream in) throws IOException {
        return new SocketTransport(socket, in, socket.getOutputStream(),
                "TCP " + socket.getRemoteSocketAddress());
    }

    @Override
    public InputStream input() {
        return in;
    }

    @Override
    public OutputStream output() {
        return out;
    }

    @Override
    public void setSoTimeout(int millis) throws IOException {
        socket.setSoTimeout(millis);
    }

    @Override
    public void close() {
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
}
