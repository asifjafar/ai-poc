package com.responsive.chatbot.poc.observability;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Records bounded-cardinality application metrics beyond Spring AI's native observations. */
@Component
public class PocMetrics {
  private final MeterRegistry registry;

  /** Initializes application metrics with the Actuator-managed registry. */
  public PocMetrics(MeterRegistry registry) {
    this.registry = registry;
  }

  /** Measures an operation and records the outcome, including exceptions. */
  public <T> T measure(
      String metric, String stage, Supplier<T> operation, Function<T, String> outcome) {
    Timer.Sample sample = Timer.start(registry);
    String status = "error";
    try {
      T result = operation.get();
      status = outcome.apply(result);
      return result;
    } finally {
      stop(sample, metric, stage, status);
    }
  }

  /** Measures an operation that can throw checked exceptions. */
  public <T> T measureChecked(
      String metric, String stage, Callable<T> operation, Function<T, String> outcome)
      throws Exception {
    Timer.Sample sample = start();
    String status = "error";
    try {
      T result = operation.call();
      status = outcome.apply(result);
      return result;
    } finally {
      stop(sample, metric, stage, status);
    }
  }

  /** Starts an operation timer for code that handles checked exceptions. */
  public Timer.Sample start() {
    return Timer.start(registry);
  }

  /** Completes a timer with a fixed stage and operation outcome. */
  public void stop(Timer.Sample sample, String metric, String stage, String outcome) {
    sample.stop(
        registry.timer(metric, "stage", stage, "outcome", outcome.toLowerCase(Locale.ROOT)));
  }

  /** Counts an event using a fixed stage and outcome. */
  public void event(String metric, String stage, String outcome) {
    registry.counter(metric, "stage", stage, "outcome", outcome).increment();
  }

  /** Records the number of tool calls or retrieved passages for a completed operation. */
  public void count(String metric, String stage, int count) {
    registry.summary(metric, "stage", stage).record(count);
  }
}
