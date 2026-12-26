package com.responsive.chatbot.poc.service;

import static org.bsc.langgraph4j.StateGraph.END;
import static org.bsc.langgraph4j.StateGraph.START;
import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.node.ApprovalNode;
import com.responsive.chatbot.poc.node.LlmAgentNode;
import com.responsive.chatbot.poc.node.ToolsNode;
import com.responsive.chatbot.poc.tools.SimpleToolExecutor;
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
  private final SimpleToolExecutor toolExecutor;
  private final ConversationMemory memory;

  /** Initializes the service with the planner and registered tool executor. */
  public GraphExecutorService(
      MyAgent chatAgent, SimpleToolExecutor toolExecutor, ConversationMemory memory) {
    this.chatAgent = chatAgent;
    this.toolExecutor = toolExecutor;
    this.memory = memory;
  }

  /** Executes the graph for the given question and session, returning its terminal response. */
  public String runGraph(String query, String memoryId) {
    UUID conversationId = UUID.fromString(memoryId);
    return memory.locked(
        conversationId,
        () -> {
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
            return response;
          } catch (Exception e) {
            log.error("Unexpected error during graph execution", e);
            throw new RuntimeException("Unexpected error in graph", e);
          }
        });
  }

  StateGraph<SimpleState> graphDefinition(boolean requireApproval) throws GraphStateException {
    String executionNode = requireApproval ? "approval" : "tools_node";
    var graph =
        new StateGraph<>(SimpleState.SCHEMA, SimpleState::new)
            .addNode("router_agent", node_async(new LlmAgentNode(chatAgent)))
            .addNode("tools_node", node_async(new ToolsNode(toolExecutor)))
            .addEdge(START, "router_agent")
            .addConditionalEdges(
                "router_agent",
                (state, ctx) ->
                    CompletableFuture.completedFuture(new Command(state.status().name())),
                Map.of("EXECUTE", executionNode, "COMPLETE", END, "FAILED", END))
            .addConditionalEdges(
                "tools_node",
                (state, ctx) ->
                    CompletableFuture.completedFuture(new Command(state.status().name())),
                Map.of(
                    "ROUTE",
                    "router_agent",
                    "EXECUTE",
                    executionNode,
                    "COMPLETE",
                    END,
                    "FAILED",
                    END));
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
}
