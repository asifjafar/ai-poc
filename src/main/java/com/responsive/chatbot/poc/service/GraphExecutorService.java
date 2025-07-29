package com.responsive.chatbot.poc.service;

import static org.bsc.langgraph4j.StateGraph.END;
import static org.bsc.langgraph4j.StateGraph.START;
import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.node.LlmAgentNode;
import com.responsive.chatbot.poc.node.ToolsNode;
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
  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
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
    } catch (Exception e) {
      log.error("Unexpected error during graph execution", e);
      throw new RuntimeException("Unexpected error in graph", e);
    }

    var result = output.messages().getLast();
    log.info("Graph execution complete. Final message: {}", result);
    return result;
  }

  //  private CompiledGraph<SimpleState> createNewGraph() throws GraphStateException {
  //    return new StateGraph<>(SimpleState.SCHEMA, SimpleState::new)
  //        .addNode("router_agent", node_async(new LlmAgentNode(chatAgent)))
  //        .addNode("tools_node", node_async(new ToolsNode(toolExecutor)))
  //        .addEdge(START, "router_agent")
  //        .addConditionalEdges(
  //            "router_agent",
  //            (state, ctx) -> {
  //              List<?> messages = (List<?>) state.value("messages").get();
  //              Object lastMessage = messages.getLast();
  //
  //              boolean hasToolCall = lastMessage.toString().contains("tool_call");
  //              String condition = hasToolCall ? "TOOL" : "NO_TOOL";
  //
  //              return CompletableFuture.completedFuture(new Command(condition));
  //            },
  //            Map.of("TOOL", "tools_node", "NO_TOOL", END))
  //        .addConditionalEdges(
  //            "tools_node",
  //            (state, ctx) -> {
  //              List<Object> messages =
  //                  Collections.singletonList(state.messages());
  //
  //              Object lastMessage = messages.getLast();
  //              String lastState = (String) ((List<?>) lastMessage).getLast();
  //              boolean anotherToolCall = lastState.contains(UserTool.TOOL_NAME);
  //              if (anotherToolCall) {
  //                try {
  //                  JsonNode node = new ObjectMapper().readTree(lastState);
  //                  String newPrompt =
  //                      "Get order for userId: " + node.get("result"); // chain tools here
  //                  state.messages().add(newPrompt);
  //                  return CompletableFuture.completedFuture(new Command("AGAIN"));
  //                } catch (JsonProcessingException e) {
  //                  throw new RuntimeException(e);
  //                }
  //              }
  //              String msg = validateToolCall(lastMessage);
  //              if(!msg.isEmpty()) {
  //                state.messages().add(msg);
  //                return CompletableFuture.completedFuture(new Command("AGAIN"));
  //              }
  //              return CompletableFuture.completedFuture(new Command("DONE"));
  //            },
  //            Map.of("AGAIN", "router_agent", "DONE", END))
  //        .compile();
  //  }

  private CompiledGraph<SimpleState> createNewGraph() throws GraphStateException {
    return new StateGraph<>(SimpleState.SCHEMA, SimpleState::new)
        .addNode("router_agent", node_async(new LlmAgentNode(chatAgent)))
        .addNode("tools_node", node_async(new ToolsNode(toolExecutor)))
        .addEdge(START, "router_agent")
        .addConditionalEdges(
            "router_agent", this::routerDecision, Map.of("TOOL", "tools_node", "NO_TOOL", END))
        .addConditionalEdges(
            "tools_node", this::toolsDecision, Map.of("AGAIN", "router_agent", "DONE", END))
        .compile();
  }

  private String validateToolCall(Object lastMessage) {
    ObjectMapper objectMapper = new ObjectMapper();

    List<?> messages = (List<?>) lastMessage;
    String lastState = (String) messages.get(messages.size() - 1);

    if (lastState.contains("Tool not found")) {
      String secondLast = (String) messages.get(messages.size() - 2);

      try {
        JsonNode secondJson = objectMapper.readTree(secondLast);
        JsonNode arguments = secondJson.get("arguments");

        String query = null;
        if (arguments.has("query")) {
          query = arguments.get("query").asText();
        } else if (arguments.has("equation")) {
          query = arguments.get("equation").asText();
        } else if (arguments.has("expression")) {
          query = arguments.get("expression").asText();
        } else if (arguments.has("question")) {
          query = arguments.get("question").asText();
        }

        if (query != null) {
          ObjectNode fallback = objectMapper.createObjectNode();
          fallback.put("tool_call", "general_chat_tool");

          ObjectNode args = objectMapper.createObjectNode();
          args.put("query", query);

          fallback.set("arguments", args);

          return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(fallback);
        }
      } catch (Exception e) {
        log.error("Unexpected error during tools_node processing", e);
        throw new RuntimeException("Unexpected error in tools_node", e);
      }
    }
    return "";
  }

  private CompletableFuture<Command> routerDecision(SimpleState state, Object ctx) {
    List<?> messages = (List<?>) state.value("messages").get();
    Object lastMessage = messages.getLast();

    boolean hasToolCall = lastMessage.toString().contains("tool_call");
    return CompletableFuture.completedFuture(new Command(hasToolCall ? "TOOL" : "NO_TOOL"));
  }

  private CompletableFuture<Command> toolsDecision(SimpleState state, Object ctx) {
    List<Object> messages = Collections.singletonList(state.messages());
    String lastState = getLastMessageAsString(messages);

    if (lastState.contains(UserTool.TOOL_NAME)) {
      String chainedPrompt = extractUserIdAndCreatePrompt(lastState);
      if (chainedPrompt != null) {
        state.messages().add(chainedPrompt);
        return CompletableFuture.completedFuture(new Command("AGAIN"));
      }
    }

    String validationMessage = validateToolCall(messages.getLast());
    if (!validationMessage.isEmpty()) {
      state.messages().add(validationMessage);
      return CompletableFuture.completedFuture(new Command("AGAIN"));
    }

    return CompletableFuture.completedFuture(new Command("DONE"));
  }

  private String extractUserIdAndCreatePrompt(String lastState) {
    try {
      JsonNode node = OBJECT_MAPPER.readTree(lastState);
      JsonNode result = node.get("result");
      if (result != null) {
        return "Get order for userId: " + result.asText();
      }
    } catch (JsonProcessingException e) {
      throw new RuntimeException("Failed to parse tool result JSON", e);
    }
    return null;
  }

  private String getLastMessageAsString(List<Object> messages) {
    Object last = messages.get(messages.size() - 1);
    if (last instanceof List<?> list && !list.isEmpty()) {
      return list.getLast().toString();
    }
    return last.toString();
  }
}
