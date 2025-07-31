package com.responsive.chatbot.poc.util;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import opennlp.tools.sentdetect.SentenceDetectorME;
import opennlp.tools.sentdetect.SentenceModel;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class PDFUtil {
  private static final Logger log = LoggerFactory.getLogger(PDFUtil.class);

  public static String extractText(String pdfFilePath) {
    ClassPathResource resource = new ClassPathResource(pdfFilePath);
    if (!resource.exists()) {
      throw new RuntimeException("File does not exists");
    }
    StringBuilder builder = new StringBuilder();
    try (PDDocument document = PDDocument.load(resource.getFile())) {
      if (document.isEncrypted()) {
        throw new IOException("Encrypted PDFs are not supported.");
      }

      int totalPages = document.getNumberOfPages();
      log.info("Total pages: " + totalPages);

      PDFTextStripper stripper = new PDFTextStripper();
      for (int i = 1; i <= totalPages; i++) {
        stripper.setStartPage(i);
        stripper.setEndPage(i);
        String text = stripper.getText(document);
        builder.append(text).append("\n");

        if (i % 10 == 0) {
          log.info("Processed page " + i);
        }
      }
      return builder.toString();
    } catch (IOException e) {
      throw new RuntimeException("Failed to extract text from PDF: " + e.getMessage(), e);
    }
  }

  /** Splits a long block of text into clean sentences using OpenNLP. */
  public static List<String> splitIntoParagraphs(String text, int minSentences, int maxSentences) {
    try (FileInputStream modelIn =
        new FileInputStream(new ClassPathResource("models/en-sent.bin").getFile())) {
      SentenceModel model = new SentenceModel(modelIn);
      SentenceDetectorME detector = new SentenceDetectorME(model);
      String[] sentences = detector.sentDetect(text);

      List<String> chunks = new ArrayList<>();
      StringBuilder currentChunk = new StringBuilder();
      int count = 0;

      for (String sentence : sentences) {
        currentChunk.append(sentence.trim()).append(" ");
        count++;

        if (count >= minSentences && (count >= maxSentences || Math.random() > 0.5)) {
          chunks.add(currentChunk.toString().trim());
          currentChunk.setLength(0);
          count = 0;
        }
      }

      if (!currentChunk.isEmpty()) {
        chunks.add(currentChunk.toString().trim());
      }
      return chunks;
    } catch (IOException e) {
      throw new RuntimeException("Failed to load sentence detection model: " + e.getMessage(), e);
    }
  }

  public static List<String> splitIntoChunks(List<String> sentences, int chunkSize, int overlap) {
    List<String> chunks = new ArrayList<>();
    int i = 0;
    while (i < sentences.size()) {
      StringBuilder chunk = new StringBuilder();
      int end = Math.min(i + chunkSize, sentences.size());
      for (int j = i; j < end; j++) {
        chunk.append(sentences.get(j)).append(" ");
      }
      chunks.add(chunk.toString().trim());
      i += (chunkSize - overlap);
    }
    return chunks;
  }

  public static List<String> splitIntoChunks(String text, int chunkSize, int overlap) {
    try (FileInputStream modelIn =
        new FileInputStream(new ClassPathResource("models/en-sent.bin").getFile())) {

      SentenceModel model = new SentenceModel(modelIn);
      SentenceDetectorME detector = new SentenceDetectorME(model);

      String[] sentences = detector.sentDetect(text);

      List<String> chunks = new ArrayList<>();
      StringBuilder currentChunk = new StringBuilder();
      List<String> buffer = new ArrayList<>();

      for (String sentence : sentences) {
        sentence = sentence.trim();
        if (sentence.isEmpty()) continue;

        buffer.add(sentence);
        currentChunk.append(sentence).append(" ");

        if (currentChunk.length() >= chunkSize) {
          chunks.add(currentChunk.toString().trim());

          // Start a new chunk with overlap from previous sentences
          currentChunk = new StringBuilder();
          int retained = Math.max(1, (int) (overlap / (double) chunkSize * buffer.size()));
          buffer = buffer.subList(buffer.size() - retained, buffer.size());

          for (String retainedSentence : buffer) {
            currentChunk.append(retainedSentence).append(" ");
          }
        }
      }

      // Add final chunk if not empty
      if (!currentChunk.isEmpty()) {
        chunks.add(currentChunk.toString().trim());
      }

      return chunks;
    } catch (IOException e) {
      throw new RuntimeException("Failed to load sentence detection model: " + e.getMessage(), e);
    }
  }

  /** Returns true if line is mostly ASCII (basic English letters and punctuation). */
  private static boolean isEnglishLine(String line) {
    // Keep lines that are at least 70% English characters
    long total = line.length();
    long asciiCount = line.chars().filter(c -> c <= 127 && Character.isLetterOrDigit(c)).count();

    return total > 0 && ((double) asciiCount / total) >= 0.7;
  }
}
