package com.responsive.chatbot.poc.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.core.Ordered;

/** Logs the messages and model completions of synchronous ChatClient calls at DEBUG level. */
public final class AiInteractionLoggingAdvisor implements CallAdvisor {
  private static final Logger log = LoggerFactory.getLogger(AiInteractionLoggingAdvisor.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Logs the request and response with a shared interaction ID when content logging is enabled. */
  @Override
  public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
    if (!log.isDebugEnabled()) {
      return chain.nextCall(request);
    }
    String id = UUID.randomUUID().toString();
    var messages =
        request.prompt().getInstructions().stream()
            .map(
                message -> {
                  Map<String, Object> entry = new LinkedHashMap<>();
                  entry.put("role", message.getMessageType().getValue());
                  entry.put("text", message.getText());
                  return entry;
                })
            .toList();
    log.debug("LLM request id={} messages={}", id, json(messages));
    try {
      ChatClientResponse response = chain.nextCall(request);
      if (response.chatResponse() == null) {
        log.debug("LLM response id={} output=null", id);
      } else {
        var outputs =
            response.chatResponse().getResults().stream()
                .map(
                    generation -> {
                      Map<String, Object> entry = new LinkedHashMap<>();
                      entry.put("text", generation.getOutput().getText());
                      entry.put("toolCalls", generation.getOutput().getToolCalls());
                      entry.put("finishReason", generation.getMetadata().getFinishReason());
                      return entry;
                    })
                .toList();
        log.debug("LLM response id={} output={}", id, json(outputs));
      }
      return response;
    } catch (RuntimeException e) {
      log.debug("LLM response id={} failed type={}", id, e.getClass().getSimpleName());
      throw e;
    }
  }

  /** Returns the advisor's name for Spring AI. */
  @Override
  public String getName() {
    return "ai-interaction-logging";
  }

  /** Runs immediately before the model-call advisor. */
  @Override
  public int getOrder() {
    return Ordered.LOWEST_PRECEDENCE - 100;
  }

  private static String json(Object value) {
    try {
      return MAPPER.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      return "<unable to serialize log content>";
    }
  }
}
