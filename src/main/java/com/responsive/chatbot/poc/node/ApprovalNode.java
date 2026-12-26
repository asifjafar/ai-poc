package com.responsive.chatbot.poc.node;

import com.responsive.chatbot.poc.model.SimpleState;
import java.util.Map;
import org.bsc.langgraph4j.action.NodeAction;
import org.bsc.langgraph4j.state.AgentState;

/** Applies a one-time human decision before the pending tool can execute. */
public class ApprovalNode implements NodeAction<SimpleState> {
  /** Consumes the decision supplied by the resume endpoint and rejects absent approval. */
  @Override
  public Map<String, Object> apply(SimpleState state) {
    boolean approved = state.<Boolean>value(SimpleState.APPROVAL).orElse(false);
    if (approved) {
      return Map.of(
          SimpleState.APPROVAL,
          AgentState.MARK_FOR_REMOVAL,
          SimpleState.STATUS,
          SimpleState.Status.EXECUTE);
    }
    return Map.of(
        SimpleState.APPROVAL, AgentState.MARK_FOR_REMOVAL,
        SimpleState.PENDING_TOOL, AgentState.MARK_FOR_REMOVAL,
        SimpleState.STATUS, SimpleState.Status.REJECTED,
        SimpleState.FINAL_RESPONSE, "The pending tool was rejected by the reviewer.");
  }
}
