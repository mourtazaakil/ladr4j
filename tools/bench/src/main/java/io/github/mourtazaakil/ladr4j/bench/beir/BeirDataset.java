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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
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
 * @param queries the text of each query, by query id; the map is copied and immutable
 * @param qrels the relevance judgments of the queries
 */
public record BeirDataset(String name, List<Document> corpus, Map<String, String> queries, Qrels qrels) {

    private static final String CORPUS_FILE = "corpus.jsonl";
    private static final String QUERIES_FILE = "queries.jsonl";
    private static final String QRELS_DIRECTORY = "qrels";
    private static final String QRELS_EXTENSION = ".tsv";
    private static final String ID_FIELD = "_id";
    private static final String TITLE_FIELD = "title";
    private static final String TEXT_FIELD = "text";
    private static final String TITLE_SEPARATOR = " ";
    private static final String QRELS_SEPARATOR = "\t";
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

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /**
     * Creates a dataset.
     *
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if {@code name} is blank
     */
    public BeirDataset {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        corpus = List.copyOf(corpus);
        queries = Map.copyOf(queries);
        Objects.requireNonNull(qrels, "qrels");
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
        var kept = new LinkedHashMap<String, String>();
        queries.keySet().stream().sorted().limit(count).forEach(id -> kept.put(id, queries.get(id)));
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
                .sorted(Map.Entry.<String, String>comparingByKey().reversed())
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
     * {@code count}. The kept documents stay in the order of the corpus; the queries and the judgments are unchanged.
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
        var kept = new HashSet<String>();
        queries.keySet().forEach(queryId -> kept.addAll(qrels.judgments(queryId).keySet()));
        corpus.stream()
                .map(Document::id)
                .filter(id -> !kept.contains(id))
                .sorted(Comparator.comparingLong(BeirDataset::sampleRank).thenComparing(Comparator.naturalOrder()))
                .limit(Math.max(0, count - kept.size()))
                .forEach(kept::add);
        var reduced =
                corpus.stream().filter(document -> kept.contains(document.id())).toList();
        return new BeirDataset(name, reduced, queries, qrels);
    }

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
     * @throws IllegalArgumentException if a file is malformed or the split has no judgment for a known query
     * @throws UncheckedIOException if a file cannot be read
     */
    public static BeirDataset load(Path directory, String split) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(split, "split");
        var qrelsFile = directory.resolve(QRELS_DIRECTORY).resolve(split + QRELS_EXTENSION);
        try {
            var allQueries = readQueries(directory.resolve(QUERIES_FILE));
            var judgments = readJudgments(qrelsFile, allQueries.keySet());
            var queries = new LinkedHashMap<String, String>();
            allQueries.forEach((id, text) -> {
                if (judgments.containsKey(id)) {
                    queries.put(id, text);
                }
            });
            var name = Objects.requireNonNull(directory.toAbsolutePath().getFileName())
                    .toString();
            return new BeirDataset(name, readCorpus(directory.resolve(CORPUS_FILE)), queries, new Qrels(judgments));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load dataset from " + directory, e);
        }
    }

    /**
     * Downloads a dataset from the BEIR download host, unless it is already in the cache, and returns its directory.
     *
     * <p>The archive is verified against the MD5 published by BEIR when one is pinned for the dataset
     * ({@code scifact}, {@code nfcorpus}, {@code fiqa} and {@code trec-covid}); other datasets are not verified. The
     * archive is written to a temporary file and extracted into a temporary directory, which is moved atomically
     * to {@code cacheDirectory/name}: a failed download leaves nothing behind. Archive entries that would be
     * extracted outside that directory are rejected.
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
        forEachJsonLine(file, node -> {
            var title = node.path(TITLE_FIELD).asString("");
            var text = node.path(TEXT_FIELD).asString("");
            var combined = (title + TITLE_SEPARATOR + text).strip();
            if (!combined.isEmpty()) {
                corpus.add(Document.of(node.path(ID_FIELD).asString(""), combined));
            }
        });
        return corpus;
    }

    private static Map<String, String> readQueries(Path file) throws IOException {
        var queries = new LinkedHashMap<String, String>();
        forEachJsonLine(
                file,
                node -> queries.put(
                        node.path(ID_FIELD).asString(""), node.path(TEXT_FIELD).asString("")));
        return queries;
    }

    /** Reads the judgments of the known queries; the first line of the file is a header. */
    private static Map<String, Map<String, Integer>> readJudgments(Path file, Set<String> knownQueries)
            throws IOException {
        var judgments = new HashMap<String, Map<String, Integer>>();
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                var columns = line.split(QRELS_SEPARATOR, -1);
                if (columns.length < QRELS_COLUMNS) {
                    throw new IllegalArgumentException("malformed judgment in " + file + ": " + line);
                }
                var queryId = columns[QUERY_COLUMN];
                if (knownQueries.contains(queryId)) {
                    var score = parseScore(columns[SCORE_COLUMN], file);
                    judgments.computeIfAbsent(queryId, id -> new HashMap<>()).put(columns[DOCUMENT_COLUMN], score);
                }
            }
        }
        return judgments;
    }

    private static int parseScore(String score, Path file) {
        try {
            return Integer.parseInt(score.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("malformed relevance score in " + file + ": " + score, e);
        }
    }

    private static void forEachJsonLine(Path file, Consumer<JsonNode> action) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            int number = 0;
            while ((line = reader.readLine()) != null) {
                number++;
                if (line.isBlank()) {
                    continue;
                }
                try {
                    action.accept(MAPPER.readTree(line));
                } catch (JacksonException e) {
                    throw new IllegalArgumentException("malformed JSON in " + file + " at line " + number, e);
                }
            }
        }
    }
}
