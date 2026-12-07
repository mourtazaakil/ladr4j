/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * An output stream that runs a handler after each flush.
 *
 * <p>The MCP SDK writes one message then flushes, so a flush tells that a message reached the client.
 */
final class FlushNotifyingOutputStream extends FilterOutputStream {

    private final Runnable onFlush;

    FlushNotifyingOutputStream(OutputStream target, Runnable onFlush) {
        super(target);
        this.onFlush = onFlush;
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws IOException {
        out.write(buffer, offset, length);
    }

    @Override
    public void flush() throws IOException {
        super.flush();
        onFlush.run();
    }
}
