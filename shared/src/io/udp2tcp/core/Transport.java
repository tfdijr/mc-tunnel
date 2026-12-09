package io.udp2tcp.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Byte-stream transport beneath the authenticated tunnel protocol. */
interface Transport {
    InputStream input() throws IOException;

    OutputStream output() throws IOException;

    void setSoTimeout(int millis) throws IOException;

    void close();

    String description();
}
