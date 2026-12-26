package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.AgentDomain;
import com.responsive.chatbot.poc.model.PlannerAction;

/** A domain-scoped planner used inside a specialist subgraph. */
public interface SpecialistAgent {
  /** Returns a proposed tool action within the supplied specialist domain. */
  PlannerAction chat(AgentDomain domain, String input);
}
