package com.responsive.chatbot.poc.service;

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

  static List<CitedClaim> validate(List<CitedClaim> claims, int evidenceCount) {
    if (claims == null) {
      throw new IllegalArgumentException("Expected an array of claims");
    }
    List<CitedClaim> draft = new ArrayList<>();
    for (CitedClaim claim : claims) {
      if (claim == null
          || claim.text() == null
          || claim.text().isBlank()
          || claim.sources() == null
          || claim.sources().isEmpty()
          || claim.text().matches("(?s).*\\[\\s*\\d+(?:[\\s,;\\-–]+\\d+)*\\s*\\].*")) {
        throw new IllegalArgumentException("Invalid cited claim");
      }
      var references = new LinkedHashSet<Integer>();
      for (Integer source : claim.sources()) {
        if (source == null || source < 1 || source > evidenceCount) {
          throw new IllegalArgumentException("Citation references an unknown evidence ID");
        }
        references.add(source);
      }
      draft.add(new CitedClaim(claim.text().strip(), List.copyOf(references)));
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
