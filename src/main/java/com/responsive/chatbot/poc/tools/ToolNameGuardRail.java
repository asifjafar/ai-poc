package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.ALLOWED_TOOLS;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailResult;

public class ToolNameGuardRail implements OutputGuardrail {

  private static final ObjectMapper mapper = new ObjectMapper();

  /**
   * Validates the planner action JSON and requests a correction for unsupported or malformed
   * actions.
   */
  @Override
  public OutputGuardrailResult validate(AiMessage responseFromLLM) {
    try {
      String content = responseFromLLM.text();

      JsonNode root = mapper.readTree(content);

      if ("finish".equals(root.path("tool_call").asText())) {
        JsonNode steps = root.path("arguments").path("steps");
        if (steps.isArray()
            && !steps.isEmpty()
            && java.util.stream.StreamSupport.stream(steps.spliterator(), false)
                .allMatch(
                    id -> id.isIntegralNumber() && id.canConvertToInt() && id.intValue() > 0)) {
          return success();
        }
        return reprompt(
            "Invalid finish action.",
            "Call finish with an arguments object containing a steps array of completed step numbers.");
      }
      if (!root.has("tool_call")) {
        return reprompt(
            "Missing required key 'tool_call'.",
            """
                                Please respond with a JSON object that includes a valid 'tool_call' from the available tools.

                                If you are not sure which tool to use, default to calling 'general_chat_tool' with the original user query.
                                """);
      }

      String tool = root.get("tool_call").asText();

      if (!ALLOWED_TOOLS.contains(tool)) {
        return reprompt(
            "Tool '" + tool + "' is not allowed.",
            """

                                If you are unsure, fallback to 'general_chat_tool'.

                                IMPORTANT: Use the original user query inside the 'arguments' like this:
                                {
                                  "tool_call": "general_chat_tool",
                                  "arguments": { "query": "<original user query>" }
                                }

                                DO NOT use this reprompt message as the value for 'query'.
                                """);
      }

      if (!root.path("arguments").isObject()) {
        return reprompt(
            "Missing or invalid arguments object.",
            "Return a JSON object with tool_call and an arguments object containing string values.");
      }

      return success();

    } catch (Exception e) {
      return reprompt(
          "Failed to parse response as JSON: " + e.getMessage(),
          "Respond with a valid JSON object like { \"tool_call\": \"tool_name\", \"arguments\": { ... } }");
    }
  }
}
