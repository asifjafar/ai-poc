package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.RetrievedChunk;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** BM25 keyword ranking over the chunks in a single document collection. */
final class Bm25Search {
  private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+");
  private static final double K1 = 1.2;
  private static final double B = 0.75;

  private record Document(RetrievedChunk chunk, Map<String, Integer> frequencies, int length) {}

  record Match(RetrievedChunk chunk, double score) {}

  private Bm25Search() {}

  static List<Match> rank(String query, List<RetrievedChunk> chunks, int limit) {
    List<String> terms = tokenize(query).stream().distinct().toList();
    if (terms.isEmpty() || chunks.isEmpty()) {
      return List.of();
    }

    List<Document> documents = chunks.stream().distinct().map(Bm25Search::document).toList();
    double averageLength = documents.stream().mapToInt(Document::length).average().orElse(0);
    if (averageLength == 0) {
      return List.of();
    }

    Map<String, Double> idf = new HashMap<>();
    for (String term : terms) {
      long documentFrequency =
          documents.stream().filter(doc -> doc.frequencies().containsKey(term)).count();
      idf.put(
          term,
          Math.log1p((documents.size() - documentFrequency + 0.5) / (documentFrequency + 0.5)));
    }

    List<Match> matches = new ArrayList<>();
    for (Document doc : documents) {
      double score = 0;
      for (String term : terms) {
        int frequency = doc.frequencies().getOrDefault(term, 0);
        double denominator = frequency + K1 * (1 - B + B * doc.length() / averageLength);
        score += idf.get(term) * frequency * (K1 + 1) / denominator;
      }
      if (score > 0) {
        matches.add(new Match(doc.chunk(), score));
      }
    }
    return matches.stream()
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
