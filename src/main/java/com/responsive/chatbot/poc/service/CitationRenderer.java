package com.responsive.chatbot.poc.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.responsive.chatbot.poc.model.RetrievedChunk;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Validates model-selected evidence IDs and renders citations from stored provenance. */
final class CitationRenderer {
  private CitationRenderer() {}

  static String render(JsonNode claims, List<RetrievedChunk> evidence) {
    if (!claims.isArray() || claims.isEmpty()) {
      throw new IllegalArgumentException("Expected supported claims");
    }
    Map<Integer, Integer> citations = new LinkedHashMap<>();
    List<String> statements = new ArrayList<>();
    for (JsonNode claim : claims) {
      JsonNode text = claim.path("text");
      JsonNode sources = claim.path("sources");
      if (!text.isTextual()
          || text.asText().isBlank()
          || !sources.isArray()
          || sources.isEmpty()
          || text.asText().matches("(?s).*\\[\\s*\\d+(?:[\\s,;\\-–]+\\d+)*\\s*\\].*")) {
        throw new IllegalArgumentException("Invalid cited claim");
      }
      var markers = new LinkedHashSet<String>();
      for (JsonNode source : sources) {
        if (!source.isIntegralNumber()
            || !source.canConvertToInt()
            || source.intValue() < 1
            || source.intValue() > evidence.size()) {
          throw new IllegalArgumentException("Citation references an unknown evidence ID");
        }
        int number = citations.computeIfAbsent(source.intValue(), ignored -> citations.size() + 1);
        markers.add("[" + number + "]");
      }
      statements.add(text.asText().strip() + " " + String.join(" ", markers));
    }
    List<String> references = new ArrayList<>();
    citations.forEach(
        (id, number) -> {
          RetrievedChunk chunk = evidence.get(id - 1);
          String location = chunk.pageNumber() == null ? "" : ", PDF page " + chunk.pageNumber();
          references.add(
              "[" + number + "] " + chunk.source() + location + ", chunk " + chunk.chunkIndex());
        });
    return String.join("\n\n", statements) + "\n\nSources\n" + String.join("\n", references);
  }
}
