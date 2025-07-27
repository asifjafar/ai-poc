package com.responsive.chatbot.poc.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.service.MyAgent;
import dev.langchain4j.data.message.AiMessage;
import java.util.List;
import java.util.Map;
import org.bsc.langgraph4j.action.NodeAction;

public class LlmAgentNode implements NodeAction<SimpleState> {
  private final MyAgent chatAgent;

  public LlmAgentNode(MyAgent chatAgent) {
    this.chatAgent = chatAgent;
  }

  @Override
  public Map<String, Object> apply(SimpleState state) {
    // Convert the last message to a user prompt for the LLM
    List<String> messages = state.messages();
    String latestMessage = messages.getLast();

    // Call the LLM
    AiMessage response = chatAgent.chat(latestMessage);
    return Map.of(
        SimpleState.MESSAGES_KEY,
        patchToolArgsWithMemoryId(
            response.text(),
            state.memoryId().get(),
            latestMessage)); // sometimes llm hallucinates, in those cases pass original query to
    // model
  }

  private String patchToolArgsWithMemoryId(
      String originalJson, String memoryId, String originalQuery) {
    try {
      ObjectMapper mapper = new ObjectMapper();
      JsonNode rawToolCall = mapper.readTree(originalJson);
      ObjectNode arguments = (ObjectNode) rawToolCall.get("arguments");

      // Inject sessionId/memoryId
      arguments.put("memoryId", memoryId);
      //            arguments.put("query", originalQuery);
      ((ObjectNode) rawToolCall).set("arguments", arguments);

      // Return modified JSON as string
      return mapper.writeValueAsString(rawToolCall);

    } catch (Exception e) {
      throw new RuntimeException("Failed to patch tool arguments", e);
    }
  }
}
