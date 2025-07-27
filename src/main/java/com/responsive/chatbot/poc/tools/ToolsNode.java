package com.responsive.chatbot.poc.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.SimpleState;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bsc.langgraph4j.action.NodeAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ToolsNode implements NodeAction<SimpleState> {
  private static final Logger log = LoggerFactory.getLogger(ToolsNode.class);
  private final ToolExecutor executor;

  public ToolsNode(ToolExecutor executor) {
    this.executor = executor;
  }

  @Override
  public Map<String, Object> apply(SimpleState state) throws Exception {
    List<?> messages = (List<?>) state.value("messages").orElse(List.of());

    if (messages.isEmpty()) {
      return Map.of(SimpleState.MESSAGES_KEY, "No messages found.");
    }

    Object last = messages.getLast();

    if (!(last instanceof String lastMessage) || !lastMessage.contains("\"tool_call\"")) {
      return Map.of(SimpleState.MESSAGES_KEY, "No tool requested.");
    }

    // Parse the last message as JSON
    ObjectMapper mapper = new ObjectMapper();
    JsonNode root = mapper.readTree(lastMessage);

    String toolName = root.get("tool_call").asText();
    String argsJson = mapper.writeValueAsString(root.get("arguments"));

    ToolExecutionRequest request =
        ToolExecutionRequest.builder().name(toolName).arguments(argsJson).build();
    log.info(request.toString());
    String toolResult = executor.execute(request, null);
    List<Object> updatedMessages = new ArrayList<>(messages);
    updatedMessages.add(toolResult);
    return Map.of(SimpleState.MESSAGES_KEY, updatedMessages);
  }
}
