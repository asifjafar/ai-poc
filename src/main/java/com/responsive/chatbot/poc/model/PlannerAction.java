package com.responsive.chatbot.poc.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Structured response shared by the supervisor and specialist planners. */
public record PlannerAction(
    @JsonProperty(value = "tool_call", required = true) String toolCall,
    @JsonProperty(required = true) Arguments arguments) {

  /** Optional fields for the selected tool or the finish action. */
  public record Arguments(String username, String userId, String query, List<Integer> steps) {}
}
