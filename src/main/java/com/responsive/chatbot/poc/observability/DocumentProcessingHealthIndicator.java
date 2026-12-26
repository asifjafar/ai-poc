package com.responsive.chatbot.poc.observability;

import com.responsive.chatbot.poc.service.DocumentProcessingStatus;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/** Reports document ingestion readiness independently of the Qdrant connection status. */
@Component
public class DocumentProcessingHealthIndicator implements HealthIndicator {
  private final DocumentProcessingStatus processing;

  /** Creates the readiness contributor used by the Actuator readiness group. */
  public DocumentProcessingHealthIndicator(DocumentProcessingStatus processing) {
    this.processing = processing;
  }

  /** Reports UP only when both bundled document collections have been initialized. */
  @Override
  public Health health() {
    var snapshot = processing.snapshot();
    return switch (snapshot.status()) {
      case READY -> Health.up().build();
      case PROCESSING -> Health.outOfService().build();
      case FAILED -> Health.down().build();
    };
  }
}
