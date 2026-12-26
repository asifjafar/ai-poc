package com.responsive.chatbot.poc.node;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.service.MyAgent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bsc.langgraph4j.action.NodeAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LlmAgentNode implements NodeAction<SimpleState> {
  private static final Logger log = LoggerFactory.getLogger(LlmAgentNode.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final MyAgent chatAgent;

  /** Creates the planning node using the configured model agent. */
  public LlmAgentNode(MyAgent chatAgent) {
    this.chatAgent = chatAgent;
  }

  /** Plans the next tool invocation or selects completed result steps from graph state. */
  @Override
  public Map<String, Object> apply(SimpleState state) {
    try {
      String input = planningInput(state);
      return decide(state, input, true);
    } catch (Exception e) {
      log.warn("Could not obtain a valid planner decision", e);
      return failure("Unable to select a tool for this request.");
    }
  }

  private Map<String, Object> decide(SimpleState state, String input, boolean allowCorrection)
      throws Exception {
    JsonNode response = MAPPER.readTree(chatAgent.chat(input).getText());
    if ("finish".equals(response.path("tool_call").asText())) {
      return finish(state, response.path("arguments").path("steps"));
    }
    if (state.toolHistory().size() >= SimpleState.MAX_TOOL_CALLS) {
      return failure("Tool execution limit reached.");
    }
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

    ToolCall call = new ToolCall(name.asText(), values);
    if (state.toolHistory().stream().anyMatch(step -> step.call().equals(call))) {
      if (allowCorrection) {
        return decide(
            state,
            input
                + "\nYour previous action repeated a completed call. "
                + "Select the step(s) that answer the question using {\"tool_call\":\"finish\",\"arguments\":{\"steps\":[stepNumbers]}}, "
                + "or call a different tool only for information still missing.",
            false);
      }
      return failure("The planner requested a repeated tool call.");
    }
    return Map.of(SimpleState.PENDING_TOOL, call, SimpleState.STATUS, SimpleState.Status.EXECUTE);
  }

  private String planningInput(SimpleState state) throws JsonProcessingException {
    List<Map<String, Object>> observations = new ArrayList<>();
    for (var step : state.toolHistory()) {
      String output = step.result().output();
      observations.add(
          Map.of(
              "step",
              step.step(),
              "tool",
              step.call().name(),
              "arguments",
              step.call().arguments(),
              "status",
              step.result().status(),
              "outputPreview",
              output.substring(0, Math.min(output.length(), 1000))));
    }
    return MAPPER.writeValueAsString(
        Map.of(
            "question",
            state.query(),
            "conversation",
            state.conversationHistory(),
            "remainingCalls",
            SimpleState.MAX_TOOL_CALLS - observations.size(),
            "history",
            observations,
            "nextDecision",
            observations.isEmpty()
                ? "Choose the first tool."
                : "Which part of the question still needs data? If all parts are answered, return finish with the relevant step numbers."));
  }

  private Map<String, Object> finish(SimpleState state, JsonNode selected) {
    var history = state.toolHistory();
    if (!selected.isArray() || selected.isEmpty()) {
      return failure("Invalid final result selection.");
    }
    List<String> answers = new ArrayList<>();
    Set<Integer> seen = new HashSet<>();
    for (JsonNode id : selected) {
      if (!id.isIntegralNumber()
          || !id.canConvertToInt()
          || id.intValue() < 1
          || id.intValue() > history.size()
          || !seen.add(id.intValue())) {
        return failure("Invalid final result selection.");
      }
      var result = history.get(id.intValue() - 1).result();
      if (result.status() != ToolResult.Status.SUCCESS
          && result.status() != ToolResult.Status.NOT_FOUND) {
        return failure("Invalid final result selection.");
      }
      answers.add(result.output());
    }
    return Map.of(
        SimpleState.STATUS,
        SimpleState.Status.COMPLETE,
        SimpleState.FINAL_RESPONSE,
        String.join("\n\n", answers));
  }

  private Map<String, Object> failure(String message) {
    return Map.of(
        SimpleState.STATUS, SimpleState.Status.FAILED, SimpleState.FINAL_RESPONSE, message);
  }
}
