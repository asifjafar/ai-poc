package com.responsive.chatbot.poc.util;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Component;

@Component
public class SemanticChunker {
  private static final Logger log = LoggerFactory.getLogger(SemanticChunker.class);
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
    long started = System.nanoTime();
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

    log.info("Semantic chunking: generating embeddings for {} sentences", sentences.size());
    List<float[]> embeddings =
        embed(
            sentences,
            completed -> log.info("Sentence embeddings: {}/{}", completed, sentences.size()));
    List<String> chunks = new ArrayList<>();
    StringBuilder current = new StringBuilder(sentences.getFirst());
    int sentenceCount = 1;
    for (int i = 1; i < sentences.size(); i++) {
      String next = sentences.get(i);
      double similarity = cosine(embeddings.get(i - 1), embeddings.get(i));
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
    log.info(
        "Semantic chunking completed: {} sentences produced {} chunks in {} ms",
        sentences.size(),
        chunks.size(),
        (System.nanoTime() - started) / 1_000_000);
    return chunks;
  }

  List<float[]> embed(List<String> texts, IntConsumer progress) {
    List<float[]> embeddings = new ArrayList<>();
    for (int i = 0; i < texts.size(); i += BATCH_SIZE) {
      List<String> segments = texts.subList(i, Math.min(i + BATCH_SIZE, texts.size()));
      List<float[]> batch = embeddingModel.embed(segments);
      if (batch.size() != segments.size()) {
        throw new IllegalStateException("Embedding count does not match input count");
      }
      embeddings.addAll(batch);
      progress.accept(embeddings.size());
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
