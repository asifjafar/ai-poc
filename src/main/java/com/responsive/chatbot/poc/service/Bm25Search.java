package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.RetrievedChunk;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Immutable BM25 inverted index over a snapshot of a document collection. */
final class Bm25Search {
  private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+");
  private static final double K1 = 1.2;
  private static final double B = 0.75;

  private record Document(RetrievedChunk chunk, Map<String, Integer> frequencies, int length) {}

  private record Posting(RetrievedChunk chunk, double weight) {}

  record Match(RetrievedChunk chunk, double score) {}

  private final Map<String, List<Posting>> postings;

  private Bm25Search(Map<String, List<Posting>> postings) {
    this.postings = postings;
  }

  static Bm25Search build(List<RetrievedChunk> chunks) {
    Map<String, RetrievedChunk> unique = new LinkedHashMap<>();
    chunks.forEach(chunk -> unique.putIfAbsent(chunk.id(), chunk));
    List<Document> documents = unique.values().stream().map(Bm25Search::document).toList();
    double averageLength = documents.stream().mapToInt(Document::length).average().orElse(0);
    if (averageLength == 0) {
      return new Bm25Search(Map.of());
    }

    Map<String, Integer> documentFrequencies = new HashMap<>();
    for (Document doc : documents) {
      doc.frequencies().keySet().forEach(term -> documentFrequencies.merge(term, 1, Integer::sum));
    }
    Map<String, List<Posting>> postings = new HashMap<>();
    for (Document doc : documents) {
      for (var entry : doc.frequencies().entrySet()) {
        String term = entry.getKey();
        int frequency = entry.getValue();
        double idf =
            Math.log1p(
                (documents.size() - documentFrequencies.get(term) + 0.5)
                    / (documentFrequencies.get(term) + 0.5));
        double denominator = frequency + K1 * (1 - B + B * doc.length() / averageLength);
        double weight = idf * frequency * (K1 + 1) / denominator;
        postings
            .computeIfAbsent(term, ignored -> new ArrayList<>())
            .add(new Posting(doc.chunk(), weight));
      }
    }
    postings.replaceAll((term, values) -> List.copyOf(values));
    return new Bm25Search(Map.copyOf(postings));
  }

  List<Match> rank(String query, int limit) {
    Map<RetrievedChunk, Double> scores = new HashMap<>();
    for (String term : tokenize(query).stream().distinct().toList()) {
      for (Posting posting : postings.getOrDefault(term, List.of())) {
        scores.merge(posting.chunk(), posting.weight(), Double::sum);
      }
    }
    return scores.entrySet().stream()
        .map(entry -> new Match(entry.getKey(), entry.getValue()))
        .sorted(
            Comparator.comparingDouble(Match::score)
                .reversed()
                .thenComparing(match -> match.chunk().id()))
        .limit(limit)
        .toList();
  }

  private static Document document(RetrievedChunk chunk) {
    List<String> tokens = tokenize(chunk.content());
    Map<String, Integer> frequencies = new HashMap<>();
    for (String token : tokens) {
      frequencies.merge(token, 1, Integer::sum);
    }
    return new Document(chunk, frequencies, tokens.size());
  }

  private static List<String> tokenize(String text) {
    return TOKEN
        .matcher(text.toLowerCase(Locale.ROOT))
        .results()
        .map(match -> match.group())
        .toList();
  }
}
