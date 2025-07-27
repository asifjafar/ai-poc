package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.ALLOWED_TOOLS;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailResult;

public class ToolNameGuardRail implements OutputGuardrail {

  private static final ObjectMapper mapper = new ObjectMapper();

  @Override
  public OutputGuardrailResult validate(AiMessage responseFromLLM) {
    try {
      String content = responseFromLLM.text();

      JsonNode root = mapper.readTree(content);

      if (!root.has("tool_call")) {
        return reprompt(
            "Missing required key 'tool_call'.",
            "Please respond with a JSON object that includes a valid 'tool_call'.");
      }

      String tool = root.get("tool_call").asText();

      if (!ALLOWED_TOOLS.contains(tool)) {
        return reprompt(
            "Tool '" + tool + "' is not allowed.",
            "Only use one of the following tool_call values: " + ALLOWED_TOOLS);
      }

      return success();

    } catch (Exception e) {
      return reprompt(
          "Failed to parse response as JSON: " + e.getMessage(),
          "Respond with a valid JSON object like { \"tool_call\": \"tool_name\", \"arguments\": { ... } }");
    }
  }
}
