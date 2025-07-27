package com.responsive.chatbot.poc.service;

import static org.bsc.langgraph4j.StateGraph.END;
import static org.bsc.langgraph4j.StateGraph.START;
import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.node.LlmAgentNode;
import com.responsive.chatbot.poc.tools.ToolsNode;
import com.responsive.chatbot.poc.tools.UserTool;
import dev.langchain4j.service.tool.ToolExecutor;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.bsc.langgraph4j.CompiledGraph;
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
  private final ToolExecutor toolExecutor;

  public GraphExecutorService(MyAgent chatAgent, ToolExecutor toolExecutor) {
    this.chatAgent = chatAgent;
    this.toolExecutor = toolExecutor;
  }

  public String runGraph(Map<String, Object> inputState) {
    SimpleState output;
    try {
      output = createNewGraph().invoke(inputState).get();
    } catch (GraphStateException e) {
      log.error("Failed to compile or run graph", e);
      throw new RuntimeException("Graph execution failed", e);
    } catch (Exception e) {
      log.error("Unexpected error during graph execution", e);
      throw new RuntimeException("Unexpected error in graph", e);
    }

    var result = output.messages().getLast();
    log.info("Graph execution complete. Final message: {}", result);
    return result;
  }

  private CompiledGraph<SimpleState> createNewGraph() throws GraphStateException {
    return new StateGraph<>(SimpleState.SCHEMA, SimpleState::new)
        .addNode("router_agent", node_async(new LlmAgentNode(chatAgent)))
        .addNode("tools_node", node_async(new ToolsNode(toolExecutor)))
        .addEdge(START, "router_agent")
        .addConditionalEdges(
            "router_agent",
            (state, ctx) -> {
              List<?> messages = (List<?>) state.value("messages").get();
              Object lastMessage = messages.getLast();

              boolean hasToolCall = lastMessage.toString().contains("tool_call");
              String condition = hasToolCall ? "TOOL" : "NO_TOOL";

              return CompletableFuture.completedFuture(new Command(condition));
            },
            Map.of("TOOL", "tools_node", "NO_TOOL", END))
        .addConditionalEdges(
            "tools_node",
            (state, ctx) -> {
              List<Object> messages =
                  Collections.singletonList(state.messages()); // Assuming this is List<Object>

              Object lastMessage = messages.getLast();
              String lastState = (String) ((List<?>) lastMessage).getLast();
              boolean anotherToolCall = lastState.contains(UserTool.TOOL_NAME);
              if (anotherToolCall) {
                try {
                  JsonNode node = new ObjectMapper().readTree(lastState);
                  String newPrompt =
                      "Get order for userId: " + node.get("result"); // chain tools here
                  state.messages().add(newPrompt);
                  return CompletableFuture.completedFuture(new Command("AGAIN"));
                } catch (JsonProcessingException e) {
                  throw new RuntimeException(e);
                }
              }
              return CompletableFuture.completedFuture(new Command("DONE"));
            },
            Map.of("AGAIN", "router_agent", "DONE", END))
        .compile();
  }
}
