package com.responsive.chatbot.poc.tools;

import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.model.ToolResult;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Checks a proposed tool round against the existing history and dependency constraints. */
public final class ParallelToolPlan {
  private ParallelToolPlan() {}

  /** Rejects oversized, repeated or dependent calls before any branch is executed. */
  public static Optional<String> validate(
      SimpleState state, List<ToolCall> calls, int maxBatchSize) {
    int remaining = SimpleState.MAX_TOOL_CALLS - state.toolHistory().size();
    if (calls.isEmpty() || calls.size() > maxBatchSize || calls.size() > remaining) {
      return Optional.of(
          "Choose at most "
              + Math.min(maxBatchSize, remaining)
              + " remaining tool calls, or finish.");
    }
    var seen = new HashSet<ToolCall>();
    state.toolHistory().forEach(step -> seen.add(step.call()));
    for (ToolCall call : calls) {
      if (!seen.add(call)) {
        return Optional.of("Choose distinct calls that have not already completed.");
      }
      if (OrderDetailsTool.TOOL_NAME.equals(call.name())
          && !hasKnownUserId(state, call.arguments().get("userId"))) {
        return Optional.of(
            "An order lookup must use an explicit or previously resolved user ID. Resolve missing IDs first.");
      }
    }
    return Optional.empty();
  }

  private static boolean hasKnownUserId(SimpleState state, String id) {
    if (id == null || id.isBlank()) {
      return false;
    }
    if (state.toolHistory().stream()
        .anyMatch(
            step ->
                UserTool.TOOL_NAME.equals(step.call().name())
                    && step.result().status() == ToolResult.Status.SUCCESS
                    && id.equals(step.result().userId()))) {
      return true;
    }
    Pattern exactId =
        Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote(id) + "(?![\\p{L}\\p{N}_])");
    return exactId.matcher(state.query()).find()
        || state.conversationHistory().stream()
            .anyMatch(message -> exactId.matcher(message.text()).find());
  }
}
