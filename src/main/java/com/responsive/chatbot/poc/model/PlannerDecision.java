package com.responsive.chatbot.poc.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** The supervisor's next independent tool actions or a single finish action. */
public record PlannerDecision(@JsonProperty(required = true) List<PlannerAction> actions) {}
