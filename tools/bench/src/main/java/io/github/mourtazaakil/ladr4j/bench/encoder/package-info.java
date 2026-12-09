/**
 * Caches and pins encoders, so that each text is encoded once for all the benchmark runs.
 *
 * <h2>Cache file format</h2>
 *
 * <p>All integers and floats of the header are big-endian, all floats of the entries are little-endian.
 *
 * <ul>
 *   <li>header: the magic number {@code 0x4C415643} (int), the format version (int, currently 1), the dimension (int),
 *       the length in bytes of the name of the similarity function (int) and that name in UTF-8, the length in bytes
 *       of the encoder identifier (int) and that identifier in UTF-8;
 *   <li>then, appended without any separator, the entries: a 128-bit key (two longs) followed by {@code dimension}
 *       little-endian floats.
 * </ul>
 *
 * <p>The key is the first 128 bits of the SHA-256 digest of a byte that tells a passage (0) from a query (1),
 * followed by the UTF-8 bytes of the text. The same text therefore has two vectors, as models that prefix queries and
 * passages differently need. A trailing partial entry, left by a crash, is ignored and truncated when the file is opened.
 */
@NullMarked
package io.github.mourtazaakil.ladr4j.bench.encoder;

import org.jspecify.annotations.NullMarked;
