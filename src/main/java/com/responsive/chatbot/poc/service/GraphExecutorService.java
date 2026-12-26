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
import java.util.concurrent.CompletableFuture;
import org.bsc.langgraph4j.GraphStateException;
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
  private final ConversationMemory memory;
  private final PocMetrics metrics;

  /** Initializes the service with the planner and registered tool executor. */
  public GraphExecutorService(
      MyAgent chatAgent,
      SpecialistAgent specialistAgent,
      SimpleToolExecutor toolExecutor,
      ConversationMemory memory,
      PocMetrics metrics) {
    this.chatAgent = chatAgent;
    this.specialistAgent = specialistAgent;
    this.toolExecutor = toolExecutor;
    this.memory = memory;
    this.metrics = metrics;
  }

  /** Executes the graph for the given question and session, returning its terminal response. */
  public String runGraph(String query, String memoryId) {
    UUID conversationId = UUID.fromString(memoryId);
    return memory.locked(
        conversationId,
        () -> {
          var sample = metrics.start();
          String outcome = "error";
          try {
            SimpleState output =
                graphDefinition(false)
                    .compile()
                    .invoke(SimpleState.input(query, memoryId, memory.snapshot(conversationId)))
                    .orElseThrow();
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
            return response;
          } catch (Exception e) {
            log.error("Unexpected error during graph execution", e);
            throw new RuntimeException("Unexpected error in graph", e);
          } finally {
            metrics.stop(sample, "app.ai.graph.execution", "chat", outcome);
          }
        });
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
                            () -> new LlmAgentNode(chatAgent).apply(state),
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
