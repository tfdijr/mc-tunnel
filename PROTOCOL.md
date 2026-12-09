# MC Tunnel Protocol v1

This document describes the wire protocol used by both the Windows and Android
clients. It is intentionally small so the same Java core can run on a desktop
JVM and on Android.

## 1. Connection detection

The server listens on one TCP port and auto-detects the transport:

- first four bytes `U2T1` (0x55 0x32 0x54 0x31): raw TCP tunnel
- first four bytes `GET `: HTTP. If `Upgrade: websocket` is present, the
  connection is upgraded to a WebSocket; otherwise a small `200 OK` health page
  is returned and the socket is closed.

This lets a Cloudflare HTTP tunnel and direct TCP clients share port 9000.

## 2. WebSocket transport

- RFC 6455, binary messages.
- Path: `/tunnel` by default.
- Client frames are masked; server frames are not.
- One tunnel frame is sent as one WebSocket binary message.
- Control frames (ping/pong/close) are handled by the transport.
- WSS uses the platform TLS trust store and HTTPS hostname verification.
- The server accepts any WebSocket path, which makes Cloudflare path rewrites
  harmless.

## 3. Handshake

All integers are unsigned big-endian.

```text
Client HELLO (58 bytes)
  magic            4   "U2T1" (0x55325431)
  version          1   0x01
  flags            1   bit0: AES-GCM enabled (secret non-empty)
  clientNonce     16   random
  clientPrefix     4   random AES-GCM nonce prefix
  tag             32   HMAC-SHA256(secret, "U2T-HELLO" || flags || nonce || prefix)

Server ACK (58 bytes)
  magic            4   "U2T1"
  version          1   0x01
  status           1   0 = OK, 1 = auth failed, 2 = encryption mismatch
  serverNonce     16   random
  serverPrefix     4   random AES-GCM nonce prefix
  tag             32   HMAC-SHA256(secret, "U2T-ACK" || status || clientNonce ||
                       serverNonce || clientPrefix || serverPrefix)
```

The client verifies the ACK tag with constant-time comparison. If the shared
secret is empty, the HMAC is still computed with a zero key but AES is disabled;
the flags byte must match on both sides, so a server with a secret cannot be
downgraded to plaintext.

## 4. Frame format

Without AES:

```text
uint32 length
uint8  type
uint32 session
uint16 payloadLength
byte[] payload
```

`length = 7 + payloadLength`, maximum payload 65,507 bytes (UDP maximum).

With AES-GCM:

```text
uint32 ciphertextLength
byte[12] nonce
byte[] ciphertext (plaintext frame + 16-byte GCM tag)
```

- Key: `HKDF-SHA256(secret, salt = clientNonce || serverNonce,
  info = "UDP2TCP-v1 encryption", 32 bytes)`.
- Nonce: `4-byte direction prefix || 8-byte big-endian counter`.
- Counter starts at 0 in each direction.
- 128-bit GCM tag.

Frame types:

| value | name | meaning |
| --- | --- | --- |
| 1 | OPEN | a new local UDP source was seen |
| 2 | DATA | UDP payload |
| 3 | CLOSE | session closed |
| 4 | PING | keepalive request |
| 5 | PONG | keepalive response |
| 6 | ERROR | human-readable error text |
| 7 | TCP_OPEN | open a remote TCP connection for this session |
| 8 | TCP_DATA | raw TCP payload chunk (16 KB max) |
| 9 | TCP_CLOSE | close the TCP session |

## 5. NetherNet / TCP forwarding

Bedrock 1.26+ uses NetherNet: the client first opens a **TCP signaling**
connection to the server port (19132), then uses **UDP** for WebRTC gameplay.
Both sides therefore expose the same port as TCP and UDP:

- Client: listens TCP + UDP on `127.0.0.1:19132`.
- Server: connects outbound TCP + UDP to `127.0.0.1:19132`.

TCP frames carry the raw byte stream:

1. Client accepts a local TCP connection, allocates a session id, sends
   `TCP_OPEN`.
2. Server connects to the fixed target TCP port and starts a reader thread.
3. Both directions send `TCP_DATA` chunks; `TCP_CLOSE` closes the socket.
4. The client writes incoming chunks to the local socket, so Minecraft's HTTP
   signaling exchange is preserved byte-for-byte.

For a remote BDS behind the tunnel, set:

```properties
server-public-ip=127.0.0.1
server-udp-ports=19132
```

so signaling tells the client to send gameplay UDP back to the local tunnel.

## 6. Session model

Client side:

- Binds TCP + UDP on (`127.0.0.1:19132` by default).
- Each distinct UDP source address gets a session id; each local TCP
  connection gets its own TCP session id.
- All sessions are multiplexed over one TCP/WSS connection.
- Incoming DATA is sent back to the original source address.
- Idle UDP sessions are closed after 120 seconds (configurable).

Server side:

- Accepts up to 64 tunnel clients.
- For every UDP session, opens a dedicated `DatagramSocket` connected to the
  fixed UDP target (`127.0.0.1:19132` by default).
- For every TCP session, opens a TCP socket to the same target.
- UDP replies and TCP bytes are wrapped as DATA frames on the same tunnel.
- This per-session source port is what lets the Bedrock server distinguish
  multiple Android players behind one tunnel connection.
- Up to 256 sessions per tunnel connection.

## 7. Keepalive / reconnect

- Client sends PING every 15 seconds.
- Server responds PONG.
- Client closes and reconnects if no frame has arrived for 45 seconds.
- Reconnect backoff: 700 ms, then 1.4 s, 2.8 s, capped at 5 seconds.
- On reconnect, client sessions are recreated lazily from new UDP datagrams.

## 8. Error handling

- Invalid magic/version/status closes the connection.
- Invalid frame length or payload length closes the connection.
- GCM failure closes the connection.
- A server-side UDP `PortUnreachableException` closes that session and reports
  an ERROR frame to the client.
- Oversized or malformed frames are rejected before allocation beyond the
  65,536-byte wire limit.
