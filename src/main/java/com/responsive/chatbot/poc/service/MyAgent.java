package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.PlannerDecision;

public interface MyAgent {
  /** Returns the planner response for the supplied graph context. */
  PlannerDecision chat(String userInput);
}
