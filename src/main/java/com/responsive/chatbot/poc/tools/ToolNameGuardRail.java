package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.ALLOWED_TOOLS;

import com.responsive.chatbot.poc.model.PlannerAction;
import com.responsive.chatbot.poc.model.PlannerDecision;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import java.util.Map;
import java.util.Optional;

/** Validates structured planner actions against application-owned tool rules. */
public class ToolNameGuardRail {

  /** Validates a supervisor decision before the graph checks dependencies and remaining budget. */
  public Optional<String> validateDecision(PlannerDecision decision) {
    if (decision == null
        || decision.actions() == null
        || decision.actions().isEmpty()
        || decision.actions().size() > SimpleState.MAX_TOOL_CALLS) {
      return Optional.of("Return between one and four actions in the actions array.");
    }
    for (PlannerAction action : decision.actions()) {
      var invalid = validate(action);
      if (invalid.isPresent()) {
        return invalid;
      }
      if ("finish".equals(action.toolCall()) && decision.actions().size() != 1) {
        return Optional.of("Finish must be the only action in the decision.");
      }
    }
    return Optional.empty();
  }

  /**
   * Returns corrective feedback for missing arguments, unsupported tools or invalid finish actions.
   */
  public Optional<String> validate(PlannerAction action) {
    if (action == null || action.toolCall() == null || action.arguments() == null) {
      return Optional.of("Return a tool_call and an arguments object.");
    }
    var arguments = action.arguments();
    if ("finish".equals(action.toolCall())) {
      if (arguments.steps() == null
          || arguments.steps().isEmpty()
          || arguments.steps().stream().anyMatch(id -> id == null || id < 1)) {
        return Optional.of("Call finish with a steps array of positive completed step numbers.");
      }
      return Optional.empty();
    }
    if (!ALLOWED_TOOLS.contains(action.toolCall())) {
      return Optional.of(
          "Select a registered tool, or general_chat_tool for ordinary chat with the original question.");
    }
    if (QuoteTool.TOOL_NAME.equals(action.toolCall())) {
      return Optional.empty();
    }
    String value = argumentValue(action);
    if (value == null || value.isBlank()) {
      return Optional.of(
          "Provide a non-blank "
              + argumentKey(action.toolCall())
              + " argument for the selected tool.");
    }
    return Optional.empty();
  }

  /** Converts a validated tool action into the graph's canonical invocation arguments. */
  public ToolCall toToolCall(PlannerAction action) {
    if (validate(action).isPresent() || "finish".equals(action.toolCall())) {
      throw new IllegalArgumentException("Expected a valid tool invocation");
    }
    if (QuoteTool.TOOL_NAME.equals(action.toolCall())) {
      return new ToolCall(action.toolCall(), Map.of());
    }
    return new ToolCall(
        action.toolCall(), Map.of(argumentKey(action.toolCall()), argumentValue(action)));
  }

  private static String argumentKey(String toolName) {
    return switch (toolName) {
      case UserTool.TOOL_NAME -> "username";
      case OrderDetailsTool.TOOL_NAME -> "userId";
      default -> "query";
    };
  }

  private static String argumentValue(PlannerAction action) {
    return switch (action.toolCall()) {
      case UserTool.TOOL_NAME -> action.arguments().username();
      case OrderDetailsTool.TOOL_NAME -> action.arguments().userId();
      default -> action.arguments().query();
    };
  }
}
