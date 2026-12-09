package io.udp2tcp.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Tiny HTTP/1.1 header reader used by the WebSocket transport. */
final class HttpHead {
    private final String firstLine;
    private final Map<String, String> headers;

    private HttpHead(String firstLine, Map<String, String> headers) {
        this.firstLine = firstLine;
        this.headers = headers;
    }

    static HttpHead read(InputStream in, String firstLine) throws IOException {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        int total = 0;
        while (true) {
            String line = readLine(in);
            if (line == null || line.isEmpty()) {
                break;
            }
            total += line.length();
            if (total > 16_384) {
                throw new IOException("HTTP 头部过大");
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).trim().toLowerCase(Locale.US);
            String value = line.substring(colon + 1).trim();
            String old = headers.get(name);
            headers.put(name, old == null ? value : old + ", " + value);
        }
        return new HttpHead(firstLine, headers);
    }

    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        while (true) {
            int value = in.read();
            if (value < 0) {
                if (bytes.size() == 0) {
                    return null;
                }
                break;
            }
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                bytes.write(value);
            }
            if (bytes.size() > 8192) {
                throw new IOException("HTTP 头部行过长");
            }
        }
        return new String(bytes.toByteArray(), "UTF-8");
    }

    String firstLine() {
        return firstLine;
    }

    String header(String name) {
        return headers.get(name.toLowerCase(Locale.US));
    }

    boolean isWebSocketUpgrade() {
        String upgrade = header("upgrade");
        String connection = header("connection");
        return upgrade != null && upgrade.toLowerCase(Locale.US).contains("websocket")
                && connection != null && connection.toLowerCase(Locale.US).contains("upgrade")
                && header("sec-websocket-key") != null;
    }

    int statusCode() {
        String[] parts = firstLine.split(" ");
        if (parts.length < 2) {
            return 0;
        }
        try {
            return Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
