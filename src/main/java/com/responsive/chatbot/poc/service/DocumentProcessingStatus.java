package com.responsive.chatbot.poc.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Publishes an immutable snapshot of startup document ingestion for HTTP and health checks. */
@Component
public class DocumentProcessingStatus {
  private static final Logger log = LoggerFactory.getLogger(DocumentProcessingStatus.class);
  private static final String IN_PROGRESS =
      "Document parsing and classification is in progress. Please try again later.";
  private volatile Snapshot current =
      new Snapshot(Status.PROCESSING, Stage.WAITING, null, null, 0, 0, 0, 0, IN_PROGRESS);
  private long startedAt;
  private long stageStartedAt;

  public enum Status {
    PROCESSING,
    READY,
    FAILED
  }

  public enum Stage {
    WAITING,
    CHECKING_COLLECTION,
    PARSING,
    SEMANTIC_CHUNKING,
    EMBEDDING,
    CLUSTERING,
    INDEXING,
    COMPLETE
  }

  /**
   * Stage counts describe the current document; document counts cover the entire initialization.
   */
  public record Snapshot(
      Status status,
      Stage stage,
      String document,
      String collection,
      int completedDocuments,
      int totalDocuments,
      int processed,
      int total,
      String message) {
    /** Returns whether requests may proceed. */
    public boolean ready() {
      return status == Status.READY;
    }
  }

  /** Returns a thread-safe view without exposing document content or exceptions. */
  public Snapshot snapshot() {
    return current;
  }

  /** Marks document ingestion as processing before any collection checks. */
  public synchronized void start(int totalDocuments) {
    startedAt = System.nanoTime();
    stageStartedAt = startedAt;
    current =
        new Snapshot(
            Status.PROCESSING, Stage.WAITING, null, null, 0, totalDocuments, 0, 0, IN_PROGRESS);
    log.info("Document initialization started: {} documents to check", totalDocuments);
  }

  /** Begins checking the next bundled document collection. */
  public synchronized void beginDocument(String document, String collection) {
    stageStartedAt = System.nanoTime();
    current =
        new Snapshot(
            Status.PROCESSING,
            Stage.CHECKING_COLLECTION,
            document,
            collection,
            current.completedDocuments(),
            current.totalDocuments(),
            0,
            0,
            IN_PROGRESS);
    log.info(
        "Document {}/{}: checking {} ({})",
        current.completedDocuments() + 1,
        current.totalDocuments(),
        document,
        collection);
  }

  /** Advances to a new ingestion phase and records the previous phase's elapsed time. */
  public synchronized void stage(Stage stage, int total) {
    log.info(
        "Document {}: {} completed in {} ms",
        current.document(),
        current.stage(),
        elapsed(stageStartedAt));
    stageStartedAt = System.nanoTime();
    current =
        new Snapshot(
            Status.PROCESSING,
            stage,
            current.document(),
            current.collection(),
            current.completedDocuments(),
            current.totalDocuments(),
            0,
            total,
            IN_PROGRESS);
    if (total > 0) {
      log.info("Document {}: {} started ({} units)", current.document(), stage, total);
    } else {
      log.info("Document {}: {} started", current.document(), stage);
    }
  }

  /** Records progress units (pages, embedding inputs or chunks) for the current phase. */
  public synchronized void progress(int processed, int total) {
    current =
        new Snapshot(
            Status.PROCESSING,
            current.stage(),
            current.document(),
            current.collection(),
            current.completedDocuments(),
            current.totalDocuments(),
            processed,
            total,
            IN_PROGRESS);
    if (processed == 0
        || processed == total
        || processed == 1
        || processed % 10 == 0
        || current.stage() == Stage.EMBEDDING) {
      log.info(
          "Document {}: {} {}/{} ({} ms elapsed)",
          current.document(),
          current.stage(),
          processed,
          total,
          elapsed(stageStartedAt));
    }
  }

  /** Marks a document indexed or confirms that its existing collection can be reused. */
  public synchronized void completeDocument(boolean reused, long chunks) {
    log.info(
        "Document {}: {} completed in {} ms",
        current.document(),
        current.stage(),
        elapsed(stageStartedAt));
    current =
        new Snapshot(
            Status.PROCESSING,
            Stage.COMPLETE,
            current.document(),
            current.collection(),
            current.completedDocuments() + 1,
            current.totalDocuments(),
            current.processed(),
            current.total(),
            IN_PROGRESS);
    log.info(
        "Document initialization {}/{}: {} {} ({} indexed chunks)",
        current.completedDocuments(),
        current.totalDocuments(),
        current.document(),
        reused ? "reused" : "indexed",
        chunks);
  }

  /** Opens the service only after every required collection has been processed successfully. */
  public synchronized void ready() {
    if (current.completedDocuments() != current.totalDocuments()) {
      throw new IllegalStateException("Not all required documents have completed initialization");
    }
    current =
        new Snapshot(
            Status.READY,
            Stage.COMPLETE,
            null,
            null,
            current.completedDocuments(),
            current.totalDocuments(),
            0,
            0,
            "Document processing is complete. Service is ready.");
    log.info(
        "Document initialization complete in {} ms; chat and workflow APIs are ready",
        elapsed(startedAt));
  }

  /** Retains the failed document and phase for progress inspection while blocking requests. */
  public synchronized void failed() {
    log.error(
        "Document initialization failed during {} for {} after {} ms",
        current.stage(),
        current.document(),
        elapsed(startedAt));
    current =
        new Snapshot(
            Status.FAILED,
            current.stage(),
            current.document(),
            current.collection(),
            current.completedDocuments(),
            current.totalDocuments(),
            current.processed(),
            current.total(),
            "Document initialization failed. Service is unavailable. Contact the service operator.");
  }

  private static long elapsed(long nanos) {
    return (System.nanoTime() - nanos) / 1_000_000;
  }
}
