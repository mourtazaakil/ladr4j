/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.mcp;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;

/**
 * An input stream that calls back when its source is exhausted, and that lets the requests already read finish first.
 *
 * <p>The MCP SDK drops the responses still being computed when it reads the end of its input, which a client that
 * writes its requests and closes the pipe immediately would see as missing answers. This stream waits for a grace
 * period before it reports the end, then runs the callback.
 */
final class EndOfInputStream extends FilterInputStream {

    /** How long the answers to the last requests may take once the input is exhausted. */
    static final Duration GRACE_PERIOD = Duration.ofSeconds(2);

    private final Runnable onEnd;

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
        try {
            Thread.sleep(GRACE_PERIOD);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            onEnd.run();
        }
    }
}
