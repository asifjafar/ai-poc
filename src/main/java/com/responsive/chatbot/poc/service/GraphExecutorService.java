package com.responsive.chatbot.poc.service;

import static org.bsc.langgraph4j.StateGraph.END;
import static org.bsc.langgraph4j.StateGraph.START;
import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

import com.responsive.chatbot.poc.model.AgentDomain;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.node.ApprovalNode;
import com.responsive.chatbot.poc.node.LlmAgentNode;
import com.responsive.chatbot.poc.node.SpecialistAgentNode;
import com.responsive.chatbot.poc.node.ToolsNode;
import com.responsive.chatbot.poc.observability.PocMetrics;
import com.responsive.chatbot.poc.tools.SimpleToolExecutor;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.GraphInput;
import org.bsc.langgraph4j.GraphStateException;
import org.bsc.langgraph4j.NodeOutput;
import org.bsc.langgraph4j.RunnableConfig;
import org.bsc.langgraph4j.StateGraph;
import org.bsc.langgraph4j.action.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class GraphExecutorService {
  private static final Logger log = LoggerFactory.getLogger(GraphExecutorService.class);
  private final MyAgent chatAgent;
  private final SpecialistAgent specialistAgent;
  private final SimpleToolExecutor toolExecutor;
  private final ParallelAgentService parallelAgents;
  private final ConversationMemory memory;
  private final PocMetrics metrics;

  /** Initializes the service with the planner and registered tool executor. */
  public GraphExecutorService(
      MyAgent chatAgent,
      SpecialistAgent specialistAgent,
      SimpleToolExecutor toolExecutor,
      ParallelAgentService parallelAgents,
      ConversationMemory memory,
      PocMetrics metrics) {
    this.chatAgent = chatAgent;
    this.specialistAgent = specialistAgent;
    this.toolExecutor = toolExecutor;
    this.parallelAgents = parallelAgents;
    this.memory = memory;
    this.metrics = metrics;
  }

  /** Public graph progress excluding prompts, tool arguments and intermediate answers. */
  public record Progress(String node, SimpleState.Status status, int completedToolCalls) {}

  /** Terminal response and outcome produced by the completed graph. */
  public record ChatResult(String response, SimpleState.Status status, int completedToolCalls) {}

  /** Executes the graph for the given question and session, returning its terminal response. */
  public String runGraph(String query, String memoryId) {
    UUID conversationId = UUID.fromString(memoryId);
    return memory.locked(
        conversationId, () -> execute(query, conversationId, null, null).response());
  }

  /** Streams node progress from the same graph and persists its completed conversation turn. */
  public ChatResult streamGraph(
      String query,
      UUID conversationId,
      Consumer<Progress> progress,
      Consumer<Runnable> registerCancellation) {
    return memory.lockedInterruptibly(
        conversationId, () -> execute(query, conversationId, progress, registerCancellation));
  }

  private ChatResult execute(
      String query,
      UUID conversationId,
      Consumer<Progress> progress,
      Consumer<Runnable> registerCancellation) {
    var sample = metrics.start();
    String outcome = "error";
    try {
      var graph = graphDefinition(false).compile();
      var input =
          GraphInput.args(
              SimpleState.input(query, conversationId.toString(), memory.snapshot(conversationId)));
      SimpleState output =
          progress == null
              ? graph.invoke(input, RunnableConfig.empty()).orElseThrow()
              : consumeStream(graph, input, progress, registerCancellation);
      String response = output.finalResponse().orElseThrow();
      if (output.status() == SimpleState.Status.COMPLETE) {
        memory.record(conversationId, query, response);
      }
      log.info(
          "Graph finished with status {} after {} tool calls",
          output.status(),
          output.toolHistory().size());
      outcome = output.status().name();
      metrics.count("app.ai.graph.tool.calls", "chat", output.toolHistory().size());
      return new ChatResult(response, output.status(), output.toolHistory().size());
    } catch (CancellationException e) {
      outcome = "cancelled";
      throw e;
    } catch (Exception e) {
      log.error("Unexpected error during graph execution", e);
      throw new RuntimeException("Unexpected error in graph", e);
    } finally {
      metrics.stop(sample, "app.ai.graph.execution", "chat", outcome);
    }
  }

  private SimpleState consumeStream(
      CompiledGraph<SimpleState> graph,
      GraphInput input,
      Consumer<Progress> progress,
      Consumer<Runnable> registerCancellation) {
    var stream = graph.stream(input, RunnableConfig.empty());
    NodeOutput<SimpleState> last = null;
    boolean completed = false;
    try {
      registerCancellation.accept(() -> stream.cancel(true));
      for (NodeOutput<SimpleState> output : stream) {
        if (stream.isCancelled() || Thread.currentThread().isInterrupted()) {
          throw new CancellationException("Graph stream cancelled");
        }
        last = output;
        if (!output.isSTART() && !output.isEND()) {
          progress.accept(
              new Progress(
                  output.node(), output.state().status(), output.state().toolHistory().size()));
        }
      }
      if (stream.isCancelled() || Thread.currentThread().isInterrupted()) {
        throw new CancellationException("Graph stream cancelled");
      }
      if (last == null || !last.isEND()) {
        throw new IllegalStateException("Graph stream ended without a terminal state");
      }
      completed = true;
      return last.state();
    } catch (RuntimeException e) {
      if (stream.isCancelled() || Thread.currentThread().isInterrupted()) {
        throw new CancellationException("Graph stream cancelled");
      }
      throw e;
    } finally {
      if (!completed) {
        stream.cancel(true);
      }
    }
  }

  StateGraph<SimpleState> graphDefinition(boolean requireApproval) throws GraphStateException {
    String executionNode = requireApproval ? "approval" : "tools_node";
    var graph =
        new StateGraph<>(SimpleState.SCHEMA, SimpleState::new)
            .addNode(
                "router_agent",
                node_async(
                    state ->
                        metrics.measure(
                            "app.ai.agent.execution",
                            "supervisor",
                            () ->
                                new LlmAgentNode(
                                        chatAgent, requireApproval ? 1 : SimpleState.MAX_TOOL_CALLS)
                                    .apply(state),
                            updates -> updates.get(SimpleState.STATUS).toString())))
            .addNode("tools_node", node_async(new ToolsNode(toolExecutor)))
            .addEdge(START, "router_agent");

    Map<String, String> routes =
        new HashMap<>(
            Map.of(
                "EXECUTE", executionNode, "COMPLETE", END, "FAILED", END, "ROUTE", "router_agent"));
    for (AgentDomain domain : AgentDomain.values()) {
      var specialist =
          new StateGraph<>(SimpleState.SCHEMA, SimpleState::new)
              .addNode(
                  "plan_tool",
                  node_async(
                      state ->
                          metrics.measure(
                              "app.ai.agent.execution",
                              domain.nodeName(),
                              () -> new SpecialistAgentNode(domain, specialistAgent).apply(state),
                              updates -> updates.get(SimpleState.STATUS).toString())))
              .addEdge(START, "plan_tool")
              .addEdge("plan_tool", END);
      graph
          .addNode(domain.nodeName(), specialist)
          .addConditionalEdges(
              domain.nodeName(),
              (state, ctx) -> CompletableFuture.completedFuture(new Command(state.status().name())),
              Map.of("EXECUTE", executionNode, "FAILED", END));
      routes.put(domain.nodeName(), domain.nodeName());
    }
    if (!requireApproval) {
      routes.put("PARALLEL", "parallel_plan");
      graph
          .addNode(
              "parallel_plan",
              node_async(
                  state ->
                      metrics.measure(
                          "app.ai.agent.parallel.execution",
                          "review",
                          () -> parallelAgents.review(state),
                          updates -> updates.get(SimpleState.STATUS).toString())))
          .addNode(
              "parallel_tools",
              node_async(
                  state ->
                      metrics.measure(
                          "app.ai.agent.parallel.execution",
                          "execute",
                          () -> parallelAgents.execute(state),
                          updates -> updates.get(SimpleState.STATUS).toString())))
          .addConditionalEdges(
              "parallel_plan",
              (state, ctx) -> CompletableFuture.completedFuture(new Command(state.status().name())),
              Map.of("PARALLEL", "parallel_tools", "FAILED", END))
          .addConditionalEdges(
              "parallel_tools",
              (state, ctx) -> CompletableFuture.completedFuture(new Command(state.status().name())),
              Map.of("ROUTE", "router_agent", "FAILED", END));
    }
    graph
        .addConditionalEdges(
            "router_agent",
            (state, ctx) -> CompletableFuture.completedFuture(new Command(route(state))),
            routes)
        .addConditionalEdges(
            "tools_node",
            (state, ctx) -> CompletableFuture.completedFuture(new Command(route(state))),
            routes);
    if (requireApproval) {
      graph
          .addNode("approval", node_async(new ApprovalNode()))
          .addConditionalEdges(
              "approval",
              (state, ctx) -> CompletableFuture.completedFuture(new Command(state.status().name())),
              Map.of("EXECUTE", "tools_node", "REJECTED", END));
    }
    return graph;
  }

  private String route(SimpleState state) {
    if (state.status() == SimpleState.Status.EXECUTE) {
      for (AgentDomain domain : AgentDomain.values()) {
        if (domain.tools().contains(state.pendingTool().name())) {
          return domain.nodeName();
        }
      }
    }
    return state.status().name();
  }
}
