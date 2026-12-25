package com.responsive.chatbot.poc.util;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Component;

@Component
public class SemanticChunker {
  private static final int MAX_CHARS = 1800;
  private static final int MAX_SENTENCES = 6;
  private static final double MIN_SIMILARITY = 0.65;
  private static final int BATCH_SIZE = 32;
  private final EmbeddingModel embeddingModel;

  /** Initializes semantic chunking with the configured embedding model. */
  public SemanticChunker(EmbeddingModel embeddingModel) {
    this.embeddingModel = embeddingModel;
  }

  /** Groups adjacent sentences by embedding similarity while limiting each chunk size. */
  public List<String> chunk(String text) {
    List<String> sentences = new ArrayList<>();
    for (String sentence : PDFUtil.sentences(text)) {
      while (sentence.length() > MAX_CHARS) {
        int split = sentence.lastIndexOf(' ', MAX_CHARS);
        if (split <= 0) {
          split = MAX_CHARS;
        }
        sentences.add(sentence.substring(0, split));
        sentence = sentence.substring(split).stripLeading();
      }
      sentences.add(sentence);
    }
    if (sentences.isEmpty()) {
      return List.of();
    }

    List<Embedding> embeddings = embed(sentences);
    List<String> chunks = new ArrayList<>();
    StringBuilder current = new StringBuilder(sentences.getFirst());
    int sentenceCount = 1;
    for (int i = 1; i < sentences.size(); i++) {
      String next = sentences.get(i);
      double similarity = cosine(embeddings.get(i - 1).vector(), embeddings.get(i).vector());
      if (similarity < MIN_SIMILARITY
          || sentenceCount >= MAX_SENTENCES
          || current.length() + next.length() + 1 > MAX_CHARS) {
        chunks.add(current.toString());
        current.setLength(0);
        sentenceCount = 0;
      }
      if (!current.isEmpty()) {
        current.append(' ');
      }
      current.append(next);
      sentenceCount++;
    }
    chunks.add(current.toString());
    return chunks;
  }

  List<Embedding> embed(List<String> texts) {
    List<Embedding> embeddings = new ArrayList<>();
    for (int i = 0; i < texts.size(); i += BATCH_SIZE) {
      List<TextSegment> segments =
          texts.subList(i, Math.min(i + BATCH_SIZE, texts.size())).stream()
              .map(TextSegment::from)
              .toList();
      List<Embedding> batch =
          embeddingModel.embed(segments.stream().map(TextSegment::text).toList()).stream()
              .map(Embedding::from)
              .toList();
      if (batch.size() != segments.size()) {
        throw new IllegalStateException("Embedding count does not match input count");
      }
      embeddings.addAll(batch);
    }
    return embeddings;
  }

  private static double cosine(float[] left, float[] right) {
    double dot = 0;
    double leftNorm = 0;
    double rightNorm = 0;
    for (int i = 0; i < left.length; i++) {
      dot += (double) left[i] * right[i];
      leftNorm += (double) left[i] * left[i];
      rightNorm += (double) right[i] * right[i];
    }
    return leftNorm == 0 || rightNorm == 0 ? 0 : dot / Math.sqrt(leftNorm * rightNorm);
  }
}
