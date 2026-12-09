/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.bench.beir;

import io.github.mourtazaakil.ladr4j.core.corpus.Document;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A dataset in the BEIR format: a corpus, queries and the relevance judgments of one split.
 *
 * <p>The text of a document is built as BEIR's own evaluation does: the title, a space and the text, stripped; a
 * document without title has its text alone. Documents whose text is blank after that are not loaded, because a
 * {@link Document} cannot be blank. Only the queries that have judgments in the chosen split are kept.
 *
 * @param name the name of the dataset, not blank
 * @param corpus the documents, in the order of the corpus file; the list is copied and immutable
 * @param queries the text of each query, by query id; not empty; the map is copied, immutable and iterates in the
 *     order of the ids, so that a run measures the queries in the same order every time
 * @param qrels the relevance judgments of the queries; every judged query is one of {@code queries}
 */
public record BeirDataset(String name, List<Document> corpus, Map<String, String> queries, Qrels qrels) {

    static final String CORPUS_FILE = "corpus.jsonl";
    static final String QUERIES_FILE = "queries.jsonl";
    private static final String QRELS_DIRECTORY = "qrels";
    private static final String QRELS_EXTENSION = ".tsv";
    private static final String ID_FIELD = "_id";
    private static final String TITLE_FIELD = "title";
    private static final String TEXT_FIELD = "text";
    private static final String TITLE_SEPARATOR = " ";
    private static final String QRELS_SEPARATOR = "\t";
    private static final Pattern INTEGER = Pattern.compile("-?\\d+");
    private static final int QRELS_COLUMNS = 3;
    private static final int QUERY_COLUMN = 0;
    private static final int DOCUMENT_COLUMN = 1;
    private static final int SCORE_COLUMN = 2;

    private static final long HASH_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long HASH_PRIME = 0x100000001b3L;
    private static final long MIX_MULTIPLIER_1 = 0xff51afd7ed558ccdL;
    private static final long MIX_MULTIPLIER_2 = 0xc4ceb9fe1a85ec53L;
    private static final int MIX_SHIFT = 33;
    private static final int BYTE_MASK = 0xff;

    private static final JsonMapper MAPPER = new JsonMapper();

    /**
     * Creates a dataset.
     *
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if {@code name} is blank, {@code queries} is empty or {@code qrels} judges a
     *     query that is not in {@code queries}
     */
    public BeirDataset {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        corpus = List.copyOf(Objects.requireNonNull(corpus, "corpus"));
        queries = Collections.unmodifiableMap(new TreeMap<>(Objects.requireNonNull(queries, "queries")));
        if (queries.isEmpty()) {
            throw new IllegalArgumentException("queries must not be empty");
        }
        for (var id : Objects.requireNonNull(qrels, "qrels").judgments().keySet()) {
            if (!queries.containsKey(id)) {
                throw new IllegalArgumentException("judged query is not in the queries: " + id);
            }
        }
    }

    /**
     * Returns a copy of this dataset reduced to some of its queries, to keep a benchmark short on a large dataset.
     *
     * <p>The queries kept are the first ones in the order of their ids, so that the same count always selects the
     * same queries. The corpus is unchanged.
     *
     * @param count the maximum number of queries kept, strictly positive
     * @return the reduced dataset, or this dataset if it has no more than {@code count} queries
     * @throws IllegalArgumentException if {@code count} is not strictly positive
     */
    public BeirDataset withQueryLimit(int count) {
        if (count <= 0) {
            throw new IllegalArgumentException("count must be strictly positive, but was " + count);
        }
        if (queries.size() <= count) {
            return this;
        }
        var kept = queries.entrySet().stream()
                .limit(count)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return new BeirDataset(name, corpus, kept, qrels.restrictedTo(kept.keySet()));
    }

    /**
     * Returns the text of the queries of this dataset that a reduced copy of it does not keep, the last ones by id
     * first. A benchmark can warm up on them without touching what it measures.
     *
     * @param evaluated a dataset made from this one by {@link #withQueryLimit(int)}, or this dataset itself
     * @return the texts of the other queries, in descending order of id; empty if {@code evaluated} keeps every query
     */
    public List<String> spareQueries(BeirDataset evaluated) {
        return queries.entrySet().stream()
                .filter(query -> !evaluated.queries().containsKey(query.getKey()))
                .sorted(Map.Entry.comparingByKey(Comparator.reverseOrder()))
                .map(Map.Entry::getValue)
                .toList();
    }

    /**
     * Returns a copy of this dataset reduced to some of its documents, to iterate quickly on a large corpus.
     *
     * <p>Every document judged for a query of this dataset is kept, whatever its score (zero included). The other
     * documents, the distractors, are then added up to {@code count} documents in a fixed pseudo-random order that
     * depends only on the document ids, so that the same count always selects the same documents and a larger count
     * selects a superset of a smaller one. A judged document is never dropped: the result may therefore exceed
     * {@code count}; a judged document absent from the corpus does not count against it. The kept documents stay in the order of the corpus; the queries and the judgments are unchanged.
     *
     * <p>Because the distractors are sampled, the corpus is easier than the full one: absolute scores on a subset are
     * higher than on the full corpus, and only comparisons between methods on the same subset are meaningful.
     *
     * @param count the number of documents to keep, judged documents included, strictly positive
     * @return the reduced dataset, or this dataset if its corpus has no more than {@code count} documents
     * @throws IllegalArgumentException if {@code count} is not strictly positive
     */
    public BeirDataset withCorpusLimit(int count) {
        if (count <= 0) {
            throw new IllegalArgumentException("count must be strictly positive, but was " + count);
        }
        if (corpus.size() <= count) {
            return this;
        }
        var judged = qrels.judgments().values().stream()
                .flatMap(documents -> documents.keySet().stream())
                .collect(Collectors.toSet());
        var kept = new HashSet<String>();
        var distractors = new ArrayList<Distractor>();
        for (var document : corpus) {
            var id = document.id();
            if (judged.contains(id)) {
                kept.add(id);
            } else {
                distractors.add(new Distractor(id, sampleRank(id)));
            }
        }
        distractors.sort(Comparator.comparingLong(Distractor::rank).thenComparing(Distractor::id));
        distractors.stream().limit(Math.max(0, count - kept.size())).forEach(distractor -> kept.add(distractor.id()));
        var reduced =
                corpus.stream().filter(document -> kept.contains(document.id())).toList();
        return new BeirDataset(name, reduced, queries, qrels);
    }

    private record Distractor(String id, long rank) {}

    /** A 64-bit hash of the id (FNV-1a, then a murmur3 finalizer to spread similar ids), used as sampling rank. */
    private static long sampleRank(String id) {
        long hash = HASH_OFFSET_BASIS;
        for (byte b : id.getBytes(StandardCharsets.UTF_8)) {
            hash = (hash ^ (b & BYTE_MASK)) * HASH_PRIME;
        }
        hash = (hash ^ (hash >>> MIX_SHIFT)) * MIX_MULTIPLIER_1;
        hash = (hash ^ (hash >>> MIX_SHIFT)) * MIX_MULTIPLIER_2;
        return hash ^ (hash >>> MIX_SHIFT);
    }

    /**
     * Loads a dataset from a directory in the BEIR format.
     *
     * <p>The directory holds {@code corpus.jsonl}, {@code queries.jsonl} and {@code qrels/<split>.tsv}. The name of
     * the dataset is the name of the directory.
     *
     * @param directory the directory of the dataset
     * @param split the split whose judgments are loaded, for example {@code "test"}
     * @return the dataset
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if a file is malformed or no query has a judgment in the split
     * @throws UncheckedIOException if a file cannot be read
     */
    public static BeirDataset load(Path directory, String split) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(split, "split");
        var qrelsFile = directory.resolve(QRELS_DIRECTORY).resolve(split + QRELS_EXTENSION);
        try {
            var queries = readQueries(directory.resolve(QUERIES_FILE));
            var judgments = readJudgments(qrelsFile, queries.keySet());
            if (judgments.isEmpty()) {
                throw new IllegalArgumentException("no query has a judgment in " + qrelsFile);
            }
            queries.keySet().retainAll(judgments.keySet());
            var name = Objects.requireNonNull(directory.toAbsolutePath().getFileName())
                    .toString();
            return new BeirDataset(name, readCorpus(directory.resolve(CORPUS_FILE)), queries, new Qrels(judgments));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load dataset from " + directory, e);
        }
    }

    /**
     * Downloads a dataset from the BEIR download host into a cache directory, unless it is already there.
     *
     * <p>See {@link BeirDownloader} for the procedure and {@link BeirArchive} for the datasets whose archive is
     * verified.
     *
     * @param name the BEIR name of the dataset, for example {@code "scifact"}
     * @param cacheDirectory the directory that holds downloaded datasets; created if it does not exist
     * @return the directory of the dataset, to pass to {@link #load(Path, String)}
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if the name is not a plain dataset name, the checksum does not match or the
     *     archive is malformed
     * @throws UncheckedIOException if the download or the extraction fails
     */
    public static Path download(String name, Path cacheDirectory) {
        Objects.requireNonNull(name, "name");
        return new BeirDownloader(BeirDownloader.DEFAULT_BASE_URI)
                .download(name, cacheDirectory, BeirArchive.md5Of(name).orElse(null));
    }

    private static List<Document> readCorpus(Path file) throws IOException {
        var corpus = new ArrayList<Document>();
        var ids = new HashSet<String>();
        forEachJsonLine(file, line -> {
            var id = line.field(ID_FIELD);
            if (!ids.add(id)) {
                throw new IllegalArgumentException(line.location() + ": duplicate document id " + id);
            }
            var title = line.node().path(TITLE_FIELD).asString("");
            var combined = (title + TITLE_SEPARATOR + line.field(TEXT_FIELD)).strip();
            if (!combined.isEmpty()) {
                corpus.add(Document.of(id, combined));
            }
        });
        return corpus;
    }

    private static Map<String, String> readQueries(Path file) throws IOException {
        var queries = new LinkedHashMap<String, String>();
        forEachJsonLine(file, line -> {
            var id = line.field(ID_FIELD);
            if (queries.put(id, line.field(TEXT_FIELD)) != null) {
                throw new IllegalArgumentException(line.location() + ": duplicate query id " + id);
            }
        });
        return queries;
    }

    /** Reads the judgments of the known queries; the first line is skipped when it is a header. */
    private static Map<String, Map<String, Integer>> readJudgments(Path file, Set<String> knownQueries)
            throws IOException {
        var judgments = new HashMap<String, Map<String, Integer>>();
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                var columns = line.split(QRELS_SEPARATOR, -1);
                if (columns.length < QRELS_COLUMNS) {
                    throw new IllegalArgumentException("malformed judgment in " + file + ": " + line);
                }
                var score = columns[SCORE_COLUMN].strip();
                boolean header = first && !INTEGER.matcher(score).matches();
                first = false;
                var queryId = columns[QUERY_COLUMN];
                if (!header && knownQueries.contains(queryId)) {
                    var documentId = columns[DOCUMENT_COLUMN];
                    var previous = judgments
                            .computeIfAbsent(queryId, id -> new HashMap<>())
                            .put(documentId, Integer.parseInt(score));
                    if (previous != null) {
                        throw new IllegalArgumentException("duplicate judgment in " + file + " for query " + queryId
                                + " and document " + documentId);
                    }
                }
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("malformed relevance score in " + file, e);
        }
        return judgments;
    }

    private static void forEachJsonLine(Path file, Consumer<JsonLine> action) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            int number = 0;
            while ((line = reader.readLine()) != null) {
                number++;
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node;
                try {
                    node = MAPPER.readTree(line);
                } catch (JacksonException e) {
                    throw new IllegalArgumentException("malformed JSON in " + file + " at line " + number, e);
                }
                action.accept(new JsonLine(node, file + ":" + number));
            }
        }
    }

    /** A parsed line of a JSON Lines file with its {@code file:line} location, for error messages. */
    private record JsonLine(JsonNode node, String location) {

        String field(String name) {
            var value = node.get(name);
            if (value == null || !value.isString()) {
                throw new IllegalArgumentException(location + ": missing field " + name);
            }
            return value.asString();
        }
    }
}
