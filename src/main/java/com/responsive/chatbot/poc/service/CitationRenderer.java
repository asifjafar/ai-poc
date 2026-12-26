package com.responsive.chatbot.poc.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.responsive.chatbot.poc.model.CitedClaim;
import com.responsive.chatbot.poc.model.RetrievedChunk;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Validates model-selected evidence IDs and renders citations from stored provenance. */
final class CitationRenderer {
  private CitationRenderer() {}

  static List<CitedClaim> parse(JsonNode claims, int evidenceCount) {
    if (!claims.isArray()) {
      throw new IllegalArgumentException("Expected an array of claims");
    }
    List<CitedClaim> draft = new ArrayList<>();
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
      var references = new LinkedHashSet<Integer>();
      for (JsonNode source : sources) {
        if (!source.isIntegralNumber()
            || !source.canConvertToInt()
            || source.intValue() < 1
            || source.intValue() > evidenceCount) {
          throw new IllegalArgumentException("Citation references an unknown evidence ID");
        }
        references.add(source.intValue());
      }
      draft.add(new CitedClaim(text.asText().strip(), List.copyOf(references)));
    }
    return List.copyOf(draft);
  }

  static String render(List<CitedClaim> claims, List<RetrievedChunk> evidence) {
    if (claims.isEmpty()) {
      throw new IllegalArgumentException("Expected verified claims");
    }
    Map<Integer, Integer> citations = new LinkedHashMap<>();
    List<String> statements = new ArrayList<>();
    for (CitedClaim claim : claims) {
      var markers = new LinkedHashSet<String>();
      for (int source : claim.sources()) {
        int number = citations.computeIfAbsent(source, ignored -> citations.size() + 1);
        markers.add("[" + number + "]");
      }
      statements.add(claim.text() + " " + String.join(" ", markers));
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
