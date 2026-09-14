package com.jobfinder.match;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * TF-IDF cosine similarity between two short texts (a job's responsibility bullets and a resume's bullets),
 * scaled 0–100. IDF is computed over a corpus of documents the caller supplies — normally every open job's
 * responsibilities — so a word common across most postings ("build", "team") is naturally down-weighted
 * relative to one distinctive to a handful of them ("Kubernetes", "trading"), same as TF-IDF over any corpus.
 */
@Component
public class TextOverlapScorer {

    private static final Pattern TOKEN = Pattern.compile("[a-z0-9]+");
    private static final Set<String> STOPWORDS = Set.of(
            "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "is", "are", "be", "as",
            "at", "by", "this", "that", "will", "you", "your", "our", "we", "team", "role", "work", "ability");

    public record Corpus(Map<String, Double> idf) {
    }

    /** {@code documents} is one string per job (its responsibilities joined); build once, reuse for every job. */
    public Corpus buildCorpus(List<String> documents) {
        Map<String, Integer> documentFrequency = new HashMap<>();
        int n = 0;
        for (String doc : documents) {
            Set<String> unique = new java.util.HashSet<>(tokenize(doc));
            if (unique.isEmpty()) {
                continue;
            }
            n++;
            for (String term : unique) {
                documentFrequency.merge(term, 1, Integer::sum);
            }
        }
        Map<String, Double> idf = new HashMap<>();
        for (Map.Entry<String, Integer> e : documentFrequency.entrySet()) {
            // Smoothed idf (as scikit-learn's default): terms unseen in the corpus get the max weight instead
            // of dividing by zero, so a resume bullet mentioning something no job posting does isn't ignored.
            idf.put(e.getKey(), Math.log((1.0 + n) / (1.0 + e.getValue())) + 1.0);
        }
        return new Corpus(idf);
    }

    /** 0–100. 50 (neutral — "can't judge") when either side has no usable text. */
    public double similarity(Corpus corpus, String textA, String textB) {
        List<String> tokensA = tokenize(textA);
        List<String> tokensB = tokenize(textB);
        if (tokensA.isEmpty() || tokensB.isEmpty()) {
            return 50.0;
        }
        Map<String, Double> vecA = tfIdfVector(tokensA, corpus);
        Map<String, Double> vecB = tfIdfVector(tokensB, corpus);
        double dot = 0, normA = 0, normB = 0;
        for (var e : vecA.entrySet()) {
            normA += e.getValue() * e.getValue();
            Double b = vecB.get(e.getKey());
            if (b != null) {
                dot += e.getValue() * b;
            }
        }
        for (double v : vecB.values()) {
            normB += v * v;
        }
        if (normA == 0 || normB == 0) {
            return 50.0;
        }
        double cosine = dot / (Math.sqrt(normA) * Math.sqrt(normB));
        return Math.max(0, Math.min(1, cosine)) * 100.0;
    }

    private Map<String, Double> tfIdfVector(List<String> tokens, Corpus corpus) {
        Map<String, Long> termFrequency = new HashMap<>();
        for (String t : tokens) {
            termFrequency.merge(t, 1L, Long::sum);
        }
        Map<String, Double> vector = new HashMap<>();
        double defaultIdf = corpus.idf().isEmpty() ? 1.0
                : corpus.idf().values().stream().mapToDouble(Double::doubleValue).max().orElse(1.0);
        for (var e : termFrequency.entrySet()) {
            double tf = e.getValue();
            double idf = corpus.idf().getOrDefault(e.getKey(), defaultIdf);
            vector.put(e.getKey(), tf * idf);
        }
        return vector;
    }

    static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        var m = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String token = m.group();
            if (token.length() >= 2 && !STOPWORDS.contains(token)) {
                tokens.add(token);
            }
        }
        return tokens;
    }
}
