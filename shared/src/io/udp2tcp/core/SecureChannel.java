package io.udp2tcp.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Authenticated (and optionally encrypted) framing over one TCP connection.
 *
 * <p>Handshake: 4-byte magic, protocol version, flags, 16-byte client nonce,
 * 4-byte client nonce prefix, 32-byte HMAC. The server answers with its nonce,
 * prefix, status and HMAC. A non-empty shared secret enables AES-256-GCM for
 * every subsequent frame.</p>
 */
final class SecureChannel {
    private static final int MAGIC = 0x55325431; // "U2T1"
    private static final int VERSION = 1;
    private static final int STATUS_OK = 0;
    private static final int STATUS_AUTH = 1;
    private static final int STATUS_PROTOCOL = 2;
    private static final int MAX_WIRE = 65_536;

    private final Transport transport;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final byte[] secret;
    private final boolean encrypted;
    private final Cipher encryptCipher;
    private final Cipher decryptCipher;
    private final SecretKeySpec key;
    private final byte[] p2pKey;
    private final byte[] sendPrefix;
    private final byte[] receivePrefix;
    private final Object sendLock = new Object();
    private long sendCounter;
    private volatile boolean closed;

    private SecureChannel(Transport transport, String secretText, boolean clientSide) throws IOException {
        this.transport = transport;
        this.secret = secretText == null ? new byte[0] : secretText.getBytes(StandardCharsets.UTF_8);
        this.encrypted = this.secret.length > 0;
        this.in = new DataInputStream(new BufferedInputStream(transport.input(), 32 * 1024));
        this.out = new DataOutputStream(new BufferedOutputStream(transport.output(), 32 * 1024));

        byte[] ownNonce = randomBytes(16);
        byte[] ownPrefix = randomBytes(4);
        byte[] clientNonce;
        byte[] serverNonce;
        byte[] peerPrefix;

        if (clientSide) {
            writeHello(ownNonce, ownPrefix);
            HandshakeAck ack = readAck();
            if (ack.status != STATUS_OK) {
                throw new IOException(statusMessage(ack.status));
            }
            byte[] expected = ackTag(ack.status, ownNonce, ack.nonce, ownPrefix, ack.prefix);
            if (!MessageDigest.isEqual(expected, ack.tag)) {
                throw new IOException("服务器认证失败，请检查共享密钥");
            }
            clientNonce = ownNonce;
            serverNonce = ack.nonce;
            peerPrefix = ack.prefix;
        } else {
            HandshakeHello hello = readHello();
            boolean authOk = MessageDigest.isEqual(
                    helloTag(hello.flags, hello.nonce, hello.prefix), hello.tag);
            boolean paramsOk = ((hello.flags & 1) != 0) == encrypted;
            int status = !authOk ? STATUS_AUTH : (!paramsOk ? STATUS_PROTOCOL : STATUS_OK);
            byte[] srvNonce = randomBytes(16);
            byte[] serverPrefix = randomBytes(4);
            byte[] tag = ackTag(status, hello.nonce, srvNonce, hello.prefix, serverPrefix);
            writeAck(status, srvNonce, serverPrefix, tag);
            if (status != STATUS_OK) {
                throw new IOException(statusMessage(status));
            }
            clientNonce = hello.nonce;
            serverNonce = srvNonce;
            peerPrefix = hello.prefix;
        }

        this.sendPrefix = ownPrefix;
        this.receivePrefix = peerPrefix;
        byte[] p2pSecret = secret.length == 0 ? new byte[32] : secret;
        this.p2pKey = hkdf(p2pSecret, concat(clientNonce, serverNonce),
                "UDP2TCP-v1 p2p".getBytes(StandardCharsets.UTF_8), 32);
        if (encrypted) {
            byte[] keyBytes = hkdf(secret, concat(clientNonce, serverNonce),
                    "UDP2TCP-v1 encryption".getBytes(StandardCharsets.UTF_8), 32);
            this.key = new SecretKeySpec(keyBytes, "AES");
            try {
                this.encryptCipher = Cipher.getInstance("AES/GCM/NoPadding");
                this.decryptCipher = Cipher.getInstance("AES/GCM/NoPadding");
            } catch (GeneralSecurityException e) {
                throw new IOException("当前运行环境不支持 AES-GCM", e);
            }
        } else {
            this.key = null;
            this.encryptCipher = null;
            this.decryptCipher = null;
        }
    }

    static SecureChannel connectClient(Transport transport, String secret) throws IOException {
        return new SecureChannel(transport, secret, true);
    }

    static SecureChannel acceptServer(Transport transport, String secret) throws IOException {
        return new SecureChannel(transport, secret, false);
    }

    boolean isEncrypted() {
        return encrypted;
    }

    byte[] p2pKey() {
        return p2pKey;
    }

    void sendFrame(byte type, int session, byte[] payload) throws IOException {
        Frame frame = new Frame(type, session, payload);
        byte[] inner = frame.encodeInner();
        synchronized (sendLock) {
            if (closed) {
                throw new IOException("连接已关闭");
            }
            try {
                if (!encrypted) {
                    out.writeInt(inner.length);
                    out.write(inner);
                } else {
                    byte[] nonce = nextNonce(sendPrefix, sendCounter++);
                    encryptCipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
                    byte[] sealed = encryptCipher.doFinal(inner);
                    out.writeInt(sealed.length);
                    out.write(nonce);
                    out.write(sealed);
                }
                out.flush();
            } catch (GeneralSecurityException e) {
                throw new IOException("加密发送失败", e);
            }
        }
    }

    Frame readFrame() throws IOException {
        if (closed) {
            throw new IOException("连接已关闭");
        }
        try {
            int length = in.readInt();
            if (length <= 0 || length > MAX_WIRE) {
                throw new IOException("隧道帧长度非法: " + length);
            }
            if (!encrypted) {
                if (length < Frame.HEADER) {
                    throw new IOException("隧道帧长度非法");
                }
                byte[] data = new byte[length];
                in.readFully(data);
                return Frame.decodeInner(data);
            }
            if (length < 16 + Frame.HEADER) {
                throw new IOException("加密帧长度非法");
            }
            byte[] nonce = new byte[12];
            in.readFully(nonce);
            byte[] sealed = new byte[length];
            in.readFully(sealed);
            decryptCipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            byte[] inner = decryptCipher.doFinal(sealed);
            return Frame.decodeInner(inner);
        } catch (GeneralSecurityException e) {
            throw new IOException("数据解密失败，连接可能被篡改", e);
        } catch (EOFException e) {
            throw new IOException("连接已被对端关闭", e);
        }
    }

    void close() {
        if (closed) {
            return;
        }
        closed = true;
        transport.close();
    }

    private void writeHello(byte[] nonce, byte[] prefix) throws IOException {
        int flags = encrypted ? 1 : 0;
        out.writeInt(MAGIC);
        out.writeByte(VERSION);
        out.writeByte(flags);
        out.write(nonce);
        out.write(prefix);
        out.write(helloTag(flags, nonce, prefix));
        out.flush();
    }

    private HandshakeHello readHello() throws IOException {
        if (in.readInt() != MAGIC) {
            throw new IOException("不是 UDP2TCP 隧道连接");
        }
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IOException("协议版本不兼容: " + version);
        }
        int flags = in.readUnsignedByte();
        byte[] nonce = new byte[16];
        byte[] prefix = new byte[4];
        byte[] tag = new byte[32];
        in.readFully(nonce);
        in.readFully(prefix);
        in.readFully(tag);
        return new HandshakeHello(flags, nonce, prefix, tag);
    }

    private void writeAck(int status, byte[] nonce, byte[] prefix, byte[] tag) throws IOException {
        out.writeInt(MAGIC);
        out.writeByte(VERSION);
        out.writeByte(status);
        out.write(nonce);
        out.write(prefix);
        out.write(tag);
        out.flush();
    }

    private HandshakeAck readAck() throws IOException {
        if (in.readInt() != MAGIC) {
            throw new IOException("服务器返回了无效的握手响应");
        }
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IOException("协议版本不兼容: " + version);
        }
        int status = in.readUnsignedByte();
        byte[] nonce = new byte[16];
        byte[] prefix = new byte[4];
        byte[] tag = new byte[32];
        in.readFully(nonce);
        in.readFully(prefix);
        in.readFully(tag);
        return new HandshakeAck(status, nonce, prefix, tag);
    }

    private byte[] helloTag(int flags, byte[] nonce, byte[] prefix) throws IOException {
        return hmac(secret, "U2T-HELLO".getBytes(StandardCharsets.UTF_8),
                new byte[]{(byte) flags}, nonce, prefix);
    }

    private byte[] ackTag(int status, byte[] clientNonce, byte[] serverNonce,
                          byte[] clientPrefix, byte[] serverPrefix) throws IOException {
        return hmac(secret, "U2T-ACK".getBytes(StandardCharsets.UTF_8),
                new byte[]{(byte) status}, clientNonce, serverNonce, clientPrefix, serverPrefix);
    }

    private static String statusMessage(int status) {
        switch (status) {
            case STATUS_AUTH:
                return "认证失败：两端共享密钥不一致";
            case STATUS_PROTOCOL:
                return "加密参数不一致：请让两端使用相同密钥设置";
            default:
                return "服务器拒绝了连接（状态 " + status + "）";
        }
    }

    private static byte[] nextNonce(byte[] prefix, long counter) {
        byte[] nonce = new byte[12];
        System.arraycopy(prefix, 0, nonce, 0, 4);
        for (int i = 0; i < 8; i++) {
            nonce[11 - i] = (byte) (counter >>> (i * 8));
        }
        return nonce;
    }

    private static byte[] randomBytes(int length) {
        byte[] data = new byte[length];
        new SecureRandom().nextBytes(data);
        return data;
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] result = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    private static byte[] hmac(byte[] key, byte[]... parts) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.length == 0 ? new byte[32] : key, "HmacSHA256"));
            for (byte[] part : parts) {
                if (part != null) {
                    mac.update(part);
                }
            }
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IOException("HMAC 初始化失败", e);
        }
    }

    private static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt.length == 0 ? new byte[32] : salt, "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(info);
            mac.update((byte) 1);
            byte[] block = mac.doFinal();
            return Arrays.copyOf(block, length);
        } catch (GeneralSecurityException e) {
            throw new IOException("密钥派生失败", e);
        }
    }

    private static final class HandshakeHello {
        final int flags;
        final byte[] nonce;
        final byte[] prefix;
        final byte[] tag;

        HandshakeHello(int flags, byte[] nonce, byte[] prefix, byte[] tag) {
            this.flags = flags;
            this.nonce = nonce;
            this.prefix = prefix;
            this.tag = tag;
        }
    }

    private static final class HandshakeAck {
        final int status;
        final byte[] nonce;
        final byte[] prefix;
        final byte[] tag;

        HandshakeAck(int status, byte[] nonce, byte[] prefix, byte[] tag) {
            this.status = status;
            this.nonce = nonce;
            this.prefix = prefix;
            this.tag = tag;
        }
    }
}
