package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.AgentDomain;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.node.SpecialistAgentNode;
import com.responsive.chatbot.poc.observability.PocMetrics;
import com.responsive.chatbot.poc.tools.ParallelToolPlan;
import com.responsive.chatbot.poc.tools.SimpleToolExecutor;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.bsc.langgraph4j.state.AgentState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Executes independent agent branches on a bounded worker pool and joins their results in plan
 * order.
 */
@Service
public class ParallelAgentService {
  private static final Logger log = LoggerFactory.getLogger(ParallelAgentService.class);
  private final SpecialistAgent specialist;
  private final SimpleToolExecutor tools;
  private final PocMetrics metrics;
  private final ThreadPoolExecutor workers;
  private final Duration timeout;

  /** Initializes a shared bounded pool for specialist review and independent tool executions. */
  public ParallelAgentService(
      SpecialistAgent specialist,
      SimpleToolExecutor tools,
      PocMetrics metrics,
      @Value("${app.agents.parallel-workers:2}") int workerCount,
      @Value("${app.agents.parallel-queue-capacity:16}") int queueCapacity,
      @Value("${app.agents.parallel-timeout:5m}") Duration timeout) {
    if (workerCount < 1 || queueCapacity < 1 || timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("Invalid parallel agent settings");
    }
    this.specialist = specialist;
    this.tools = tools;
    this.metrics = metrics;
    this.timeout = timeout;
    workers =
        new ThreadPoolExecutor(
            workerCount,
            workerCount,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(queueCapacity),
            Thread.ofPlatform().name("parallel-agent-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());
  }

  /**
   * Fans out specialist reviews against one immutable input snapshot and validates the joined plan.
   */
  public Map<String, Object> review(SimpleState state) {
    List<ToolCall> proposals = state.pendingBatch();
    if (proposals.size() < 2
        || ParallelToolPlan.validate(state, proposals, SimpleState.MAX_TOOL_CALLS).isPresent()) {
      return failure("Invalid parallel tool plan.");
    }
    metrics.count("app.ai.agent.parallel.batch.size", "review", proposals.size());
    var tasks =
        proposals.stream()
            .<Callable<Optional<ToolCall>>>map(proposal -> () -> reviewOne(state, proposal))
            .toList();
    List<Optional<ToolCall>> reviewed = runBatch(tasks, Optional::empty, "review");
    if (reviewed.stream().anyMatch(Optional::isEmpty)) {
      return failure("A specialist could not validate its parallel assignment.");
    }
    List<ToolCall> calls = reviewed.stream().map(Optional::orElseThrow).toList();
    if (ParallelToolPlan.validate(state, calls, SimpleState.MAX_TOOL_CALLS).isPresent()) {
      return failure("Specialist reviews produced a conflicting or dependent parallel plan.");
    }
    return Map.of(
        SimpleState.PENDING_BATCH, calls, SimpleState.STATUS, SimpleState.Status.PARALLEL);
  }

  private Optional<ToolCall> reviewOne(SimpleState parent, ToolCall proposal) {
    AgentDomain domain =
        Arrays.stream(AgentDomain.values())
            .filter(candidate -> candidate.tools().contains(proposal.name()))
            .findFirst()
            .orElseThrow();
    Map<String, Object> branch =
        new LinkedHashMap<>(
            SimpleState.input(parent.query(), parent.memoryId(), parent.conversationHistory()));
    branch.put(SimpleState.TOOL_HISTORY, List.copyOf(parent.toolHistory()));
    branch.put(SimpleState.PENDING_TOOL, proposal);
    branch.put(SimpleState.PENDING_BATCH, List.copyOf(parent.pendingBatch()));
    branch.put(SimpleState.STATUS, SimpleState.Status.EXECUTE);
    Map<String, Object> result =
        metrics.measure(
            "app.ai.agent.execution",
            domain.nodeName(),
            () -> new SpecialistAgentNode(domain, specialist).apply(new SimpleState(branch)),
            updates -> updates.get(SimpleState.STATUS).toString());
    if (result.get(SimpleState.STATUS) == SimpleState.Status.EXECUTE
        && result.get(SimpleState.PENDING_TOOL) instanceof ToolCall call
        && proposal.equals(call)) {
      return Optional.of(call);
    }
    return Optional.empty();
  }

  /** Executes the reviewed independent tool calls and appends the outcomes in supervisor order. */
  public Map<String, Object> execute(SimpleState state) {
    List<ToolCall> calls = state.pendingBatch();
    if (calls.size() < 2
        || ParallelToolPlan.validate(state, calls, SimpleState.MAX_TOOL_CALLS).isPresent()) {
      return failure("Invalid reviewed parallel tool plan.");
    }
    metrics.count("app.ai.agent.parallel.batch.size", "execute", calls.size());
    List<Callable<ToolResult>> tasks =
        calls.stream()
            .<Callable<ToolResult>>map(
                call ->
                    () -> {
                      log.info("Executing parallel tool {}", call.name());
                      return tools.execute(call, state.memoryId(), state.conversationHistory());
                    })
            .toList();
    List<ToolResult> results =
        runBatch(
            tasks,
            () -> ToolResult.failed("Parallel tool execution could not complete."),
            "execute");
    List<SimpleState.ToolExecution> history = new ArrayList<>();
    for (int i = 0; i < calls.size(); i++) {
      history.add(
          new SimpleState.ToolExecution(
              state.toolHistory().size() + i + 1, calls.get(i), results.get(i)));
    }
    Map<String, Object> updates = new LinkedHashMap<>();
    updates.put(SimpleState.TOOL_HISTORY, history);
    updates.put(SimpleState.PENDING_BATCH, AgentState.MARK_FOR_REMOVAL);
    Optional<ToolResult> failed =
        results.stream()
            .filter(
                result ->
                    result.status() != ToolResult.Status.SUCCESS
                        && result.status() != ToolResult.Status.NOT_FOUND)
            .findFirst();
    if (failed.isPresent()) {
      updates.putAll(failure(failed.orElseThrow().output()));
    } else {
      updates.put(SimpleState.STATUS, SimpleState.Status.ROUTE);
    }
    return updates;
  }

  private Map<String, Object> failure(String message) {
    return Map.of(
        SimpleState.PENDING_BATCH,
        AgentState.MARK_FOR_REMOVAL,
        SimpleState.STATUS,
        SimpleState.Status.FAILED,
        SimpleState.FINAL_RESPONSE,
        message);
  }

  private <T> List<T> runBatch(List<Callable<T>> tasks, Supplier<T> fallback, String stage) {
    long deadline = System.nanoTime() + timeout.toNanos();
    List<Future<T>> futures = new ArrayList<>();
    try {
      for (Callable<T> task : tasks) {
        try {
          futures.add(workers.submit(task));
        } catch (RejectedExecutionException e) {
          metrics.event("app.ai.agent.parallel.fallbacks", stage, "rejected");
          futures.add(CompletableFuture.completedFuture(fallback.get()));
        }
      }
      List<T> results = new ArrayList<>();
      for (Future<T> future : futures) {
        try {
          results.add(future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS));
        } catch (TimeoutException e) {
          future.cancel(true);
          metrics.event("app.ai.agent.parallel.fallbacks", stage, "timeout");
          results.add(fallback.get());
        } catch (ExecutionException | CancellationException e) {
          metrics.event("app.ai.agent.parallel.fallbacks", stage, "error");
          results.add(fallback.get());
        }
      }
      return List.copyOf(results);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new CancellationException("Parallel agent execution interrupted");
    } finally {
      futures.stream().filter(future -> !future.isDone()).forEach(future -> future.cancel(true));
      workers.purge();
    }
  }

  /** Stops the shared parallel agent workers when the application shuts down. */
  @PreDestroy
  public void shutdown() {
    workers
        .shutdownNow()
        .forEach(
            task -> {
              if (task instanceof Future<?> future) {
                future.cancel(false);
              }
            });
  }
}
