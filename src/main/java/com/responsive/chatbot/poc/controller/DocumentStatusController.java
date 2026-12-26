package com.responsive.chatbot.poc.controller;

import com.responsive.chatbot.poc.service.DocumentProcessingStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Allows callers to poll document initialization independently of chat availability. */
@RestController
@RequestMapping("/api/v1")
public class DocumentStatusController {
  private final DocumentProcessingStatus processing;

  /** Creates a progress endpoint backed by the shared ingestion status. */
  public DocumentStatusController(DocumentProcessingStatus processing) {
    this.processing = processing;
  }

  /** Returns the current startup phase, document and progress counts. */
  @GetMapping("/status")
  public ResponseEntity<DocumentProcessingStatus.Snapshot> status() {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(processing.snapshot());
  }
}
