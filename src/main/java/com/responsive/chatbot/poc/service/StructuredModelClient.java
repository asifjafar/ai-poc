package com.responsive.chatbot.poc.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import org.springframework.ai.azure.openai.AzureOpenAiChatOptions;
import org.springframework.ai.azure.openai.AzureOpenAiResponseFormat;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Requests schema-guided, strongly typed responses through the shared Spring AI ChatClient. */
@Component
public class StructuredModelClient {
  private static final ObjectMapper MAPPER = strictMapper();
  private final ChatClient client;
  private final boolean ollama;
  private final ModelRouting routing;

  /** Token budgets cap structured calls by role. */
  public enum Budget {
    PLANNER(256),
    SUPERVISOR(512),
    DECISION(256),
    SHORT_GENERATION(256),
    ANSWER(1024),
    VERIFICATION(1024);

    private final int tokens;

    Budget(int tokens) {
      this.tokens = tokens;
    }
  }

  /** Identifies malformed structured responses without propagating model output in exceptions. */
  public static class InvalidOutputException extends RuntimeException {
    private InvalidOutputException() {
      super("Model did not return a valid structured response");
    }
  }

  /** Uses the configured chat provider and its existing JSON response mode. */
  public StructuredModelClient(ChatClient client, Environment environment) {
    this.client = client;
    this.ollama = "ollama".equals(environment.getProperty("spring.ai.model.chat"));
    this.routing = new ModelRouting(environment);
  }

  /** Requests the schema derived from the response type and converts the returned entity. */
  public <T> T call(Class<T> type, String system, String input, Budget budget) {
    try {
      T response =
          client
              .prompt()
              .options(options(budget))
              .system(system)
              .user(input)
              .call()
              .entity(new BeanOutputConverter<>(type, MAPPER));
      if (response == null) {
        throw new InvalidOutputException();
      }
      return response;
    } catch (RuntimeException e) {
      if (e.getCause() instanceof JsonProcessingException) {
        throw new InvalidOutputException();
      }
      throw e;
    }
  }

  private ChatOptions options(Budget budget) {
    ModelRouting.Role role =
        switch (budget) {
          case PLANNER, SUPERVISOR -> ModelRouting.Role.PLANNING;
          case DECISION -> ModelRouting.Role.CLASSIFICATION;
          case ANSWER, SHORT_GENERATION -> ModelRouting.Role.GENERATION;
          case VERIFICATION -> ModelRouting.Role.VERIFICATION;
        };
    String model = routing.model(role);

    if (ollama) {
      var builder = OllamaChatOptions.builder().format("json").numPredict(budget.tokens);
      if (model != null) builder.model(model);
      if (budget == Budget.PLANNER || budget == Budget.SUPERVISOR) {
        builder.numCtx(4096);
      }
      return builder.build();
    }
    // todo: Use an Azure deployment that supports JSON object mode.
    var builder =
        AzureOpenAiChatOptions.builder()
            .maxTokens(budget.tokens)
            .responseFormat(
                AzureOpenAiResponseFormat.builder()
                    .type(AzureOpenAiResponseFormat.Type.JSON_OBJECT)
                    .build());
    if (model != null) builder.deploymentName(model);
    return builder.build();
  }

  private static ObjectMapper strictMapper() {
    var mapper =
        JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .build();
    mapper
        .coercionConfigFor(LogicalType.Textual)
        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
    return mapper;
  }
}
