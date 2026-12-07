/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * An input stream that runs a handler when its source is exhausted, before it reports the end to its reader.
 *
 * <p>The MCP SDK drops the responses still being computed when it reads the end of its input, which a client that
 * writes its requests and closes the pipe immediately would see as missing answers. The handler is the place to wait
 * for them: the end is reported to the reader only after it returned. The handler runs once, on the thread that reads
 * the end, however many times the end is read.
 */
final class EndOfInputStream extends FilterInputStream {

    private final Runnable onEnd;
    private final AtomicBoolean ended = new AtomicBoolean();

    EndOfInputStream(InputStream source, Runnable onEnd) {
        super(source);
        this.onEnd = onEnd;
    }

    @Override
    public int read() throws IOException {
        int value = super.read();
        if (value < 0) {
            end();
        }
        return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int count = super.read(buffer, offset, length);
        if (count < 0) {
            end();
        }
        return count;
    }

    private void end() {
        if (ended.compareAndSet(false, true)) {
            onEnd.run();
        }
    }
}
