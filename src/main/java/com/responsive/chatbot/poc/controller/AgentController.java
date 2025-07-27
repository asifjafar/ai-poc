package com.responsive.chatbot.poc.controller;

import static com.responsive.chatbot.poc.model.SimpleState.MEMORY_ID;
import static com.responsive.chatbot.poc.model.SimpleState.MESSAGES_KEY;

import com.responsive.chatbot.poc.model.UserQuery;
import com.responsive.chatbot.poc.service.GraphExecutorService;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(("/api/v1"))
public class AgentController {
  private static final Logger log = LoggerFactory.getLogger(AgentController.class);

  private final GraphExecutorService graphExecutor;

  public AgentController(GraphExecutorService graphExecutor) {
    this.graphExecutor = graphExecutor;
  }

  @PostMapping("/hints")
  public String getMatches(@RequestBody UserQuery query) {
    return graphExecutor.runGraph(Map.of(MESSAGES_KEY, List.of(query.query), MEMORY_ID, "12343"));
  }
}
