package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.ApprovalRequest;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.model.WorkflowRun;
import com.responsive.chatbot.poc.observability.PocMetrics;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.bsc.langgraph4j.CompileConfig;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.GraphInput;
import org.bsc.langgraph4j.RunnableConfig;
import org.bsc.langgraph4j.checkpoint.FileSystemSaver;
import org.bsc.langgraph4j.state.StateSnapshot;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Executes human-reviewed workflows using durable LangGraph4j checkpoints. */
@Service
public class WorkflowService {
  private static final String APPROVAL_NODE = "approval";
  private final CompiledGraph<SimpleState> graph;
  private final ConversationMemory memory;
  private final PocMetrics metrics;
  // A fixed lock set serializes inspection and decisions for each workflow in this application.
  private final ReentrantLock[] locks = new ReentrantLock[64];

  /** Creates the approval graph with a persistent checkpoint directory. */
  public WorkflowService(
      GraphExecutorService executor,
      ConversationMemory memory,
      PocMetrics metrics,
      @Value("${app.workflow.checkpoint-dir:./checkpoints}") String checkpointDirectory)
      throws Exception {
    this.memory = memory;
    this.metrics = metrics;
    var definition = executor.graphDefinition(true);
    Path directory = Path.of(checkpointDirectory);
    // On POSIX systems, protect newly created checkpoint directories from other users.
    if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
      Files.createDirectories(
          directory,
          PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
    } else {
      Files.createDirectories(directory);
    }
    var saver = new FileSystemSaver(directory, definition.getStateSerializer());
    graph =
        definition.compile(
            CompileConfig.builder()
                .checkpointSaver(saver)
                .interruptBefore(APPROVAL_NODE)
                .releaseThread(false)
                .build());
    Arrays.setAll(locks, ignored -> new ReentrantLock());
  }

  /** Starts a new isolated workflow and returns its first pause or terminal result. */
  public WorkflowRun start(String query, UUID conversationId) {
    return metrics.measure(
        "app.ai.workflow.execution",
        "start",
        () -> startWorkflow(query, conversationId),
        run -> run.status().name());
  }

  private WorkflowRun startWorkflow(String query, UUID conversationId) {
    if (query == null || query.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question is required");
    }
    UUID id = UUID.randomUUID();
    var config = config(id);
    graph.invoke(
        GraphInput.args(
            SimpleState.input(query, conversationId.toString(), memory.snapshot(conversationId))),
        config);
    return completeTurn(id, conversationId);
  }

  /** Reads the latest saved workflow state without executing any tools. */
  public WorkflowRun get(UUID id, UUID conversationId) {
    var lock = lock(id);
    lock.lock();
    try {
      return inspect(id, conversationId);
    } finally {
      lock.unlock();
    }
  }

  /** Resumes exactly the checkpoint presented to the reviewer with a one-time decision. */
  public WorkflowRun decide(UUID id, UUID conversationId, ApprovalRequest request) {
    return metrics.measure(
        "app.ai.workflow.execution",
        "resume",
        () -> resumeWorkflow(id, conversationId, request),
        run -> run.status().name());
  }

  private WorkflowRun resumeWorkflow(UUID id, UUID conversationId, ApprovalRequest request) {
    if (request == null || request.checkpointId() == null || request.approved() == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Checkpoint ID and approval decision are required");
    }
    var lock = lock(id);
    lock.lock();
    try {
      WorkflowRun current = inspect(id, conversationId);
      if (current.status() != WorkflowRun.Status.PENDING_APPROVAL
          || !current.checkpointId().equals(request.checkpointId())) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "This approval checkpoint is no longer pending");
      }
      metrics.event(
          "app.ai.workflow.decisions", "approval", request.approved() ? "approved" : "rejected");
      graph.invoke(GraphInput.resume(Map.of(SimpleState.APPROVAL, request.approved())), config(id));
      return completeTurn(id, conversationId);
    } finally {
      lock.unlock();
    }
  }

  private WorkflowRun inspect(UUID id, UUID conversationId) {
    StateSnapshot<SimpleState> snapshot =
        graph
            .stateOf(config(id))
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workflow not found"));
    SimpleState state = snapshot.state();
    if (!state.memoryId().equals(conversationId.toString())) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workflow not found");
    }
    WorkflowRun.Status status;
    ToolCall pending = null;
    if (APPROVAL_NODE.equals(snapshot.nextNodeId())) {
      status = WorkflowRun.Status.PENDING_APPROVAL;
      pending = state.pendingTool();
    } else {
      status =
          switch (state.status()) {
            case COMPLETE -> WorkflowRun.Status.COMPLETE;
            case FAILED -> WorkflowRun.Status.FAILED;
            case REJECTED -> WorkflowRun.Status.REJECTED;
            default -> WorkflowRun.Status.INTERRUPTED;
          };
    }
    return new WorkflowRun(
        id,
        conversationId,
        snapshot.checkpointId(),
        status,
        pending,
        state.finalResponse().orElse(null),
        state.toolHistory().size());
  }

  private WorkflowRun completeTurn(UUID id, UUID conversationId) {
    WorkflowRun result = inspect(id, conversationId);
    if (result.status() == WorkflowRun.Status.COMPLETE
        || result.status() == WorkflowRun.Status.REJECTED
        || result.status() == WorkflowRun.Status.FAILED) {
      metrics.count("app.ai.graph.tool.calls", "workflow", result.completedToolCalls());
    }
    if (result.status() == WorkflowRun.Status.COMPLETE) {
      String question = graph.getState(config(id)).state().query();
      memory.record(conversationId, question, result.response());
    }
    return result;
  }

  private RunnableConfig config(UUID id) {
    return RunnableConfig.builder().threadId(id.toString()).build();
  }

  private ReentrantLock lock(UUID id) {
    return locks[Math.floorMod(id.hashCode(), locks.length)];
  }
}
