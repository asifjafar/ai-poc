package com.responsive.chatbot.poc.node;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.AgentDomain;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.service.SpecialistAgent;
import com.responsive.chatbot.poc.tools.OrderDetailsTool;
import com.responsive.chatbot.poc.tools.QuoteTool;
import com.responsive.chatbot.poc.tools.UserTool;
import java.util.HashMap;
import java.util.Map;
import org.bsc.langgraph4j.action.NodeAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Refines the supervisor's proposed tool call inside a domain-specific subgraph. */
public class SpecialistAgentNode implements NodeAction<SimpleState> {
  private static final Logger log = LoggerFactory.getLogger(SpecialistAgentNode.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final AgentDomain domain;
  private final SpecialistAgent agent;

  /** Creates a specialist with its domain and scoped planning model. */
  public SpecialistAgentNode(AgentDomain domain, SpecialistAgent agent) {
    this.domain = domain;
    this.agent = agent;
  }

  /** Selects a domain-authorized tool request without executing it. */
  @Override
  public Map<String, Object> apply(SimpleState state) {
    try {
      Map<String, Object> input = new HashMap<>(LlmAgentNode.planningContext(state));
      input.put("supervisorProposal", state.pendingTool());
      input.put("allowedTools", domain.tools());
      String context = MAPPER.writeValueAsString(input);
      for (int attempt = 0; attempt < 2; attempt++) {
        ToolCall call;
        try {
          call = parse(MAPPER.readTree(agent.chat(domain, context).getText()));
        } catch (JsonProcessingException e) {
          context += "\nReturn valid JSON with a permitted tool name and arguments.";
          continue;
        }
        if (call != null
            && state.toolHistory().stream().noneMatch(step -> step.call().equals(call))
            && state.toolHistory().size() < SimpleState.MAX_TOOL_CALLS) {
          log.info("Specialist {} selected {}", domain.nodeName(), call.name());
          return Map.of(
              SimpleState.PENDING_TOOL, call, SimpleState.STATUS, SimpleState.Status.EXECUTE);
        }
        context =
            context + "\nReturn a permitted, non-repeated tool call with valid string arguments.";
      }
    } catch (Exception e) {
      log.warn("Specialist {} failed to select a tool", domain.nodeName(), e);
    }
    return Map.of(
        SimpleState.STATUS,
        SimpleState.Status.FAILED,
        SimpleState.FINAL_RESPONSE,
        "The specialist could not select a valid tool.");
  }

  private ToolCall parse(JsonNode response) {
    if (response == null || !response.isObject()) {
      return null;
    }
    String name = response.path("tool_call").asText();
    JsonNode arguments = response.path("arguments");
    if (!domain.tools().contains(name) || !arguments.isObject()) {
      return null;
    }
    String key =
        switch (name) {
          case UserTool.TOOL_NAME -> "username";
          case OrderDetailsTool.TOOL_NAME -> "userId";
          default -> "query";
        };
    if (QuoteTool.TOOL_NAME.equals(name)) {
      return new ToolCall(name, Map.of());
    }
    JsonNode value = arguments.path(key);
    if (!value.isTextual() || value.asText().isBlank()) {
      return null;
    }
    return new ToolCall(name, Map.of(key, value.asText()));
  }
}
