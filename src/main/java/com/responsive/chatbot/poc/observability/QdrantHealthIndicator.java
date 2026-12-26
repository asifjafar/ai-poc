package com.responsive.chatbot.poc.observability;

import static com.responsive.chatbot.poc.constants.AppConstant.CLAUSE_COLLECTION;
import static com.responsive.chatbot.poc.constants.AppConstant.POLICY_COLLECTION;

import io.qdrant.client.QdrantClient;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/** Reports whether Qdrant and the application's document collections are available. */
@Component
public class QdrantHealthIndicator implements HealthIndicator {
  private final QdrantClient client;

  /** Creates a health indicator using the application's existing Qdrant connection. */
  public QdrantHealthIndicator(QdrantClient client) {
    this.client = client;
  }

  /** Checks collection availability with a bounded deadline. */
  @Override
  public Health health() {
    try {
      var collections = client.listCollectionsAsync(Duration.ofSeconds(2)).get(2, TimeUnit.SECONDS);
      return collections.containsAll(java.util.List.of(CLAUSE_COLLECTION, POLICY_COLLECTION))
          ? Health.up().build()
          : Health.down().build();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Health.down().build();
    } catch (Exception e) {
      return Health.down().build();
    }
  }
}
