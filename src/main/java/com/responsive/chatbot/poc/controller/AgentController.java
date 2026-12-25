package com.responsive.chatbot.poc.controller;

import com.responsive.chatbot.poc.model.UserQuery;
import com.responsive.chatbot.poc.service.GraphExecutorService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class AgentController {
  private final GraphExecutorService graphExecutor;

  /** Creates the chat endpoint with its graph execution service. */
  public AgentController(GraphExecutorService graphExecutor) {
    this.graphExecutor = graphExecutor;
  }

  /** Processes a chat request in the configured sample session and returns the graph response. */
  @PostMapping("/chat")
  public String getMatches(@RequestBody UserQuery query) {
    return graphExecutor.runGraph(query.query, "12343");
  }
}
