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
 * An input stream that runs a handler once when its source is exhausted or fails, before it reports that to its reader.
 *
 * <p>The MCP SDK drops the responses still being computed when it reads the end of its input. The handler lets the
 * server learn of the end, which a failing read would otherwise hide. It runs on the thread that reads the end.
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
        try {
            int value = super.read();
            if (value < 0) {
                end();
            }
            return value;
        } catch (IOException e) {
            end();
            throw e;
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        try {
            int count = super.read(buffer, offset, length);
            if (count < 0) {
                end();
            }
            return count;
        } catch (IOException e) {
            end();
            throw e;
        }
    }

    private void end() {
        if (ended.compareAndSet(false, true)) {
            onEnd.run();
        }
    }
}
