package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.AgentDomain;
import org.springframework.ai.chat.messages.AssistantMessage;

/** A domain-scoped planner used inside a specialist subgraph. */
public interface SpecialistAgent {
  /** Returns a proposed tool action within the supplied specialist domain. */
  AssistantMessage chat(AgentDomain domain, String input);
}
