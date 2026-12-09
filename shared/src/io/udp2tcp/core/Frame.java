package io.udp2tcp.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

final class Frame {
    static final byte OPEN = 1;
    static final byte DATA = 2;
    static final byte CLOSE = 3;
    static final byte PING = 4;
    static final byte PONG = 5;
    static final byte ERROR = 6;
    static final byte TCP_OPEN = 7;
    static final byte TCP_DATA = 8;
    static final byte TCP_CLOSE = 9;
    static final byte P2P_INFO = 10;

    static final int MAX_PAYLOAD = 65_507;
    static final int HEADER = 7;

    final byte type;
    final int session;
    final byte[] payload;

    Frame(byte type, int session, byte[] payload) {
        this.type = type;
        this.session = session;
        this.payload = payload == null ? new byte[0] : payload;
    }

    byte[] encodeInner() throws IOException {
        if (payload.length > MAX_PAYLOAD) {
            throw new IOException("UDP 数据包过大: " + payload.length);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(HEADER + payload.length);
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(type);
        out.writeInt(session);
        out.writeShort(payload.length);
        out.write(payload);
        out.flush();
        return bytes.toByteArray();
    }

    static Frame decodeInner(byte[] data) throws IOException {
        if (data.length < HEADER) {
            throw new IOException("隧道帧长度非法");
        }
        byte type = data[0];
        int session = ((data[1] & 0xFF) << 24) | ((data[2] & 0xFF) << 16)
                | ((data[3] & 0xFF) << 8) | (data[4] & 0xFF);
        int length = ((data[5] & 0xFF) << 8) | (data[6] & 0xFF);
        if (length > MAX_PAYLOAD || data.length != HEADER + length) {
            throw new IOException("隧道帧载荷长度非法");
        }
        byte[] payload = Arrays.copyOfRange(data, HEADER, data.length);
        return new Frame(type, session, payload);
    }

    static String typeName(byte type) {
        switch (type) {
            case OPEN: return "OPEN";
            case DATA: return "DATA";
            case CLOSE: return "CLOSE";
            case PING: return "PING";
            case PONG: return "PONG";
            case ERROR: return "ERROR";
            case TCP_OPEN: return "TCP_OPEN";
            case TCP_DATA: return "TCP_DATA";
            case TCP_CLOSE: return "TCP_CLOSE";
            case P2P_INFO: return "P2P_INFO";
            default: return "TYPE-" + type;
        }
    }
}
