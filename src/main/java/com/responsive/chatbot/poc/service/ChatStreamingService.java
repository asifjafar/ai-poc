package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.observability.PocMetrics;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Bridges cancellable LangGraph4j execution to a bounded server-sent event stream. */
@Service
public class ChatStreamingService {
  private static final Logger log = LoggerFactory.getLogger(ChatStreamingService.class);
  private final GraphExecutorService graph;
  private final PocMetrics metrics;
  private final ThreadPoolExecutor workers;
  private final ScheduledThreadPoolExecutor heartbeats;
  private final Set<StreamSession> sessions = ConcurrentHashMap.newKeySet();
  private final Duration timeout;
  private final Duration heartbeatInterval;

  /** Creates the bounded stream workers and heartbeat scheduler. */
  public ChatStreamingService(
      GraphExecutorService graph,
      PocMetrics metrics,
      @Value("${app.streaming.max-connections:4}") int maxConnections,
      @Value("${app.streaming.timeout:10m}") Duration timeout,
      @Value("${app.streaming.heartbeat-interval:15s}") Duration heartbeatInterval) {
    if (maxConnections < 1
        || timeout.toMillis() < 1
        || heartbeatInterval.toMillis() < 1
        || heartbeatInterval.compareTo(timeout) >= 0) {
      throw new IllegalArgumentException("Invalid SSE streaming configuration");
    }
    this.graph = graph;
    this.metrics = metrics;
    this.timeout = timeout;
    this.heartbeatInterval = heartbeatInterval;
    workers =
        new ThreadPoolExecutor(
            maxConnections,
            maxConnections,
            0,
            TimeUnit.MILLISECONDS,
            new SynchronousQueue<>(),
            Thread.ofPlatform().name("chat-stream-", 0).factory());
    heartbeats =
        new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().name("chat-heartbeat-", 0).factory());
    heartbeats.setRemoveOnCancelPolicy(true);
  }

  /**
   * Opens an SSE stream and starts one graph execution; overload is rejected before sending data.
   */
  public SseEmitter start(String question, UUID conversationId) {
    var session = new StreamSession(question, conversationId);
    sessions.add(session);
    try {
      workers.execute(session.task);
    } catch (RejectedExecutionException e) {
      sessions.remove(session);
      metrics.event("app.ai.streaming.connections", "chat", "rejected");
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Chat streaming capacity reached");
    }
    return session.emitter;
  }

  private final class StreamSession {
    private final SseEmitter emitter = new SseEmitter(timeout.toMillis());
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicReference<Runnable> graphCancellation = new AtomicReference<>();
    private final AtomicReference<ScheduledFuture<?>> heartbeat = new AtomicReference<>();
    private final FutureTask<Void> task;

    private StreamSession(String question, UUID conversationId) {
      task =
          new FutureTask<>(
              () -> {
                run(question, conversationId);
                return null;
              });
      emitter.onCompletion(() -> disconnect("disconnected"));
      emitter.onError(error -> disconnect("disconnected"));
      emitter.onTimeout(
          () -> {
            disconnect("timeout");
            emitter.complete();
          });
    }

    private void run(String question, UUID conversationId) {
      try {
        send("started", Map.of("conversationId", conversationId));
        var scheduled =
            heartbeats.scheduleAtFixedRate(
                this::heartbeat,
                heartbeatInterval.toMillis(),
                heartbeatInterval.toMillis(),
                TimeUnit.MILLISECONDS);
        heartbeat.set(scheduled);
        if (closed.get()) {
          stopHeartbeat();
          return;
        }
        var result =
            graph.streamGraph(
                question,
                conversationId,
                progress -> send("progress", progress),
                this::registerCancellation);
        if (result.status() == SimpleState.Status.COMPLETE) {
          finish("answer", result, "complete");
        } else {
          finish(
              "error", Map.of("message", result.response(), "status", result.status()), "failed");
        }
      } catch (CancellationException e) {
        if (!closed.get()) {
          finish("error", Map.of("message", "Chat execution cancelled."), "cancelled");
        }
      } catch (Exception e) {
        if (!closed.get()) {
          log.warn("Chat SSE execution failed", e);
          finish("error", Map.of("message", "Unable to complete the chat request."), "error");
        }
      } finally {
        stopHeartbeat();
        graphCancellation.set(null);
        sessions.remove(this);
      }
    }

    private void registerCancellation(Runnable cancellation) {
      graphCancellation.set(cancellation);
      if (closed.get()) {
        cancelGraph();
      }
    }

    private synchronized void send(String name, Object data) {
      if (closed.get()) {
        throw new CancellationException("Chat stream closed");
      }
      try {
        emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
      } catch (IOException | IllegalStateException e) {
        disconnect("disconnected");
        throw new CancellationException("Chat stream disconnected");
      }
    }

    private synchronized void heartbeat() {
      if (closed.get()) {
        return;
      }
      try {
        emitter.send(SseEmitter.event().comment("keep-alive"));
      } catch (IOException | IllegalStateException e) {
        disconnect("disconnected");
      }
    }

    private synchronized void finish(String name, Object data, String outcome) {
      if (!closed.compareAndSet(false, true)) {
        return;
      }
      stopHeartbeat();
      try {
        emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        metrics.event("app.ai.streaming.connections", "chat", outcome);
        emitter.complete();
      } catch (IOException | IllegalStateException e) {
        metrics.event("app.ai.streaming.connections", "chat", "disconnected");
      }
    }

    private void disconnect(String outcome) {
      if (closed.compareAndSet(false, true)) {
        stopHeartbeat();
        try {
          cancelGraph();
        } finally {
          task.cancel(true);
          sessions.remove(this);
          metrics.event("app.ai.streaming.connections", "chat", outcome);
        }
      }
    }

    private void cancelGraph() {
      Runnable cancellation = graphCancellation.getAndSet(null);
      if (cancellation != null) {
        cancellation.run();
      }
    }

    private void stopHeartbeat() {
      ScheduledFuture<?> scheduled = heartbeat.getAndSet(null);
      if (scheduled != null) {
        scheduled.cancel(false);
      }
    }
  }

  /** Stops streaming workers and heartbeat tasks during application shutdown. */
  @PreDestroy
  public void shutdown() {
    workers.shutdown();
    sessions.forEach(
        session -> {
          session.disconnect("shutdown");
          session.emitter.complete();
        });
    workers.shutdownNow();
    heartbeats.shutdownNow();
  }
}
