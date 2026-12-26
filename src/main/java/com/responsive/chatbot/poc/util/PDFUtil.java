package com.responsive.chatbot.poc.util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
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

  /** Text extracted from a physical PDF page, numbered from one. */
  public record PageText(int pageNumber, String text) {}

  /** Extracts text from every page of a classpath PDF in document order. */
  public static String extractText(String pdfFilePath) {
    return String.join("\n", extractPages(pdfFilePath).stream().map(PageText::text).toList());
  }

  /** Extracts each physical PDF page separately so chunks can retain accurate page metadata. */
  public static List<PageText> extractPages(String pdfFilePath) {
    return extractPages(pdfFilePath, (processed, total) -> {});
  }

  /** Extracts page text while reporting the completed and total physical page count. */
  public static List<PageText> extractPages(
      String pdfFilePath, BiConsumer<Integer, Integer> progress) {
    ClassPathResource resource = new ClassPathResource(pdfFilePath);
    try (var input = resource.getInputStream();
        PDDocument document = PDDocument.load(input)) {
      if (document.isEncrypted()) {
        throw new IOException("Encrypted PDFs are not supported.");
      }
      List<PageText> pages = new ArrayList<>();
      PDFTextStripper stripper = new PDFTextStripper();
      int total = document.getNumberOfPages();
      progress.accept(0, total);
      for (int page = 1; page <= total; page++) {
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        pages.add(new PageText(page, stripper.getText(document)));
        progress.accept(page, total);
      }
      log.info("Extracted {} pages from {}", pages.size(), pdfFilePath);
      return List.copyOf(pages);
    } catch (IOException e) {
      throw new IllegalStateException("Failed to extract text from PDF: " + pdfFilePath, e);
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
