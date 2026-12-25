package com.responsive.chatbot.poc.controller;

import com.responsive.chatbot.poc.model.UserQuery;
import com.responsive.chatbot.poc.service.GraphExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class AgentController {
  private static final Logger log = LoggerFactory.getLogger(AgentController.class);

  private final GraphExecutorService graphExecutor;

  public AgentController(GraphExecutorService graphExecutor) {
    this.graphExecutor = graphExecutor;
  }

  @PostMapping("/chat")
  public String getMatches(@RequestBody UserQuery query) {
    return graphExecutor.runGraph(query.query, "12343");
  }
}
