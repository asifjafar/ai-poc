package com.responsive.chatbot.poc.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.service.MyAgent;
import com.responsive.chatbot.poc.tools.ParallelToolPlan;
import com.responsive.chatbot.poc.tools.ToolNameGuardRail;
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
  private final int maxBatchSize;

  /** Creates the planning node using the configured model agent. */
  public LlmAgentNode(MyAgent chatAgent, int maxBatchSize) {
    this.chatAgent = chatAgent;
    this.maxBatchSize = maxBatchSize;
  }

  /** Plans the next tool invocation or selects completed result steps from graph state. */
  @Override
  public Map<String, Object> apply(SimpleState state) {
    try {
      Map<String, Object> context = new HashMap<>(planningContext(state));
      context.put(
          "maxBatchSize",
          Math.min(maxBatchSize, SimpleState.MAX_TOOL_CALLS - state.toolHistory().size()));
      String input = MAPPER.writeValueAsString(context);
      return decide(state, input, true);
    } catch (Exception e) {
      log.warn("Could not obtain a valid planner decision", e);
      return failure("Unable to select a tool for this request.");
    }
  }

  private Map<String, Object> decide(SimpleState state, String input, boolean allowCorrection)
      throws Exception {
    var response = chatAgent.chat(input);
    ToolNameGuardRail guard = new ToolNameGuardRail();
    if (guard.validateDecision(response).isPresent()) {
      return failure("Invalid planner decision.");
    }
    var actions = response.actions();
    if ("finish".equals(actions.getFirst().toolCall())) {
      return finish(state, actions.getFirst().arguments().steps());
    }
    if (state.toolHistory().size() >= SimpleState.MAX_TOOL_CALLS) {
      return failure("Tool execution limit reached.");
    }
    var calls = actions.stream().map(guard::toToolCall).toList();
    var invalid = ParallelToolPlan.validate(state, calls, maxBatchSize);
    if (invalid.isPresent()) {
      if (allowCorrection) {
        return decide(
            state, input + "\nCorrect your previous decision. " + invalid.orElseThrow(), false);
      }
      return failure("The planner requested an invalid or repeated tool plan.");
    }
    if (calls.size() == 1) {
      return Map.of(
          SimpleState.PENDING_TOOL,
          calls.getFirst(),
          SimpleState.STATUS,
          SimpleState.Status.EXECUTE);
    }
    return Map.of(
        SimpleState.PENDING_BATCH, calls, SimpleState.STATUS, SimpleState.Status.PARALLEL);
  }

  static Map<String, Object> planningContext(SimpleState state) {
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
    return Map.of(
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
            ? "Choose the first independent tool action(s)."
            : "Which parts of the question still need data? Plan independent calls with known arguments. If all parts are answered, return finish with the relevant step numbers.");
  }

  private Map<String, Object> finish(SimpleState state, List<Integer> selected) {
    var history = state.toolHistory();
    if (selected == null || selected.isEmpty()) {
      return failure("Invalid final result selection.");
    }
    List<String> answers = new ArrayList<>();
    Set<Integer> seen = new HashSet<>();
    for (Integer id : selected) {
      if (id == null || id < 1 || id > history.size() || !seen.add(id)) {
        return failure("Invalid final result selection.");
      }
      var result = history.get(id - 1).result();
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
