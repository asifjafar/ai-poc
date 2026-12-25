package com.responsive.chatbot.poc.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.service.MyAgent;
import java.util.HashMap;
import java.util.Map;
import org.bsc.langgraph4j.action.NodeAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LlmAgentNode implements NodeAction<SimpleState> {
  private static final Logger log = LoggerFactory.getLogger(LlmAgentNode.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final MyAgent chatAgent;

  public LlmAgentNode(MyAgent chatAgent) {
    this.chatAgent = chatAgent;
  }

  @Override
  public Map<String, Object> apply(SimpleState state) {
    try {
      JsonNode response = MAPPER.readTree(chatAgent.chat(state.prompt()).text());
      JsonNode name = response.path("tool_call");
      JsonNode arguments = response.path("arguments");
      if (!name.isTextual() || name.asText().isBlank() || !arguments.isObject()) {
        throw new IllegalArgumentException("Expected a tool name and arguments object");
      }
      Map<String, String> values = new HashMap<>();
      var fields = arguments.fields();
      while (fields.hasNext()) {
        var field = fields.next();
        if ("memoryId".equals(field.getKey())) {
          continue; // Session identity comes from graph input.
        }
        if (!field.getValue().isTextual()) {
          throw new IllegalArgumentException("Tool arguments must be strings");
        }
        values.put(field.getKey(), field.getValue().asText());
      }

      return Map.of(
          SimpleState.PENDING_TOOL,
          new ToolCall(name.asText(), values),
          SimpleState.STATUS,
          SimpleState.Status.EXECUTE);
    } catch (Exception e) {
      log.warn("Could not obtain a valid tool request", e);
      return Map.of(
          SimpleState.STATUS,
          SimpleState.Status.FAILED,
          SimpleState.FINAL_RESPONSE,
          "Unable to select a tool for this request.");
    }
  }
}
