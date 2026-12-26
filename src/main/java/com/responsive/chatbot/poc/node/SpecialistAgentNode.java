package com.responsive.chatbot.poc.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.AgentDomain;
import com.responsive.chatbot.poc.model.PlannerAction;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.service.SpecialistAgent;
import com.responsive.chatbot.poc.service.StructuredModelClient.InvalidOutputException;
import com.responsive.chatbot.poc.tools.ParallelToolPlan;
import com.responsive.chatbot.poc.tools.ToolNameGuardRail;
import java.util.HashMap;
import java.util.List;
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
      if (!state.pendingBatch().isEmpty()) {
        input.put("parallelAssignments", state.pendingBatch());
      }
      input.put("allowedTools", domain.tools());
      String context = MAPPER.writeValueAsString(input);
      for (int attempt = 0; attempt < 2; attempt++) {
        ToolCall call;
        try {
          call = parse(agent.chat(domain, context));
        } catch (InvalidOutputException e) {
          context += "\nReturn valid JSON with a permitted tool name and arguments.";
          continue;
        }
        if (call != null
            && (state.pendingBatch().isEmpty() || call.equals(state.pendingTool()))
            && ParallelToolPlan.validate(state, List.of(call), 1).isEmpty()) {
          log.info("Specialist {} selected {}", domain.nodeName(), call.name());
          return Map.of(
              SimpleState.PENDING_TOOL, call, SimpleState.STATUS, SimpleState.Status.EXECUTE);
        }
        context =
            context
                + "\nReturn a permitted, non-repeated tool call with grounded arguments. If this is a parallel assignment, confirm your exact supervisor proposal.";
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

  private ToolCall parse(PlannerAction response) {
    ToolNameGuardRail guard = new ToolNameGuardRail();
    if (guard.validate(response).isPresent() || !domain.tools().contains(response.toolCall())) {
      return null;
    }
    return guard.toToolCall(response);
  }
}
