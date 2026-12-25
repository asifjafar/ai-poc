package com.responsive.chatbot.poc.util;

import java.io.IOException;
import java.util.Arrays;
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

  /** Extracts text from every page of a classpath PDF in document order. */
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

  /** Detects sentence boundaries for semantic chunking. */
  public static List<String> sentences(String text) {
    try (var modelIn = new ClassPathResource("models/en-sent.bin").getInputStream()) {
      SentenceDetectorME detector = new SentenceDetectorME(new SentenceModel(modelIn));
      return Arrays.stream(detector.sentDetect(text))
          .map(sentence -> sentence.replaceAll("\\s+", " ").trim())
          .filter(sentence -> !sentence.isEmpty())
          .toList();
    } catch (IOException e) {
      throw new IllegalStateException("Failed to load sentence detection model", e);
    }
  }
}
