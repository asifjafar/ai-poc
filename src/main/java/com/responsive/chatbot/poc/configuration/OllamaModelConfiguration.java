package com.responsive.chatbot.poc.configuration;

import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolMetadata;
import com.responsive.chatbot.poc.service.MyAgent;
import com.responsive.chatbot.poc.service.VectorStoreService;
import com.responsive.chatbot.poc.tools.*;
import com.responsive.chatbot.poc.util.SessionMemoryManager;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.ollama.OllamaChatModel;
import dev.langchain4j.model.ollama.OllamaLanguageModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.ToolExecutor;
import java.util.Comparator;
import java.util.List;

import org.bsc.langgraph4j.GraphStateException;
import org.bsc.langgraph4j.agent.AgentEx;
import org.bsc.langgraph4j.agentexecutor.AgentExecutor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class OllamaModelConfiguration {

  @Bean
  public OllamaLanguageModel createLanguageModel() {
    return OllamaLanguageModel.builder()
        .baseUrl("http://localhost:11434")
        .modelName("mistral")
        .temperature(0.0)
        .build();
  }

  @Bean
  public OllamaChatModel createChatModel() {
    return OllamaChatModel.builder()
        .baseUrl("http://localhost:11434")
        .modelName("mistral")
        .responseFormat(ResponseFormat.JSON)
        //                .logRequests(true)
        //                .logResponses(true)
        .build();
  }

  @Bean
  public MyAgent agent(
      OllamaChatModel model,
      ApplicationContext context,
      SessionMemoryManager sessionMemoryManager) {
    return AiServices.builder(MyAgent.class)
        .chatModel(model)
        .maxSequentialToolsInvocations(3)
        .outputGuardrails(new ToolNameGuardRail())
        //        .chatMemoryProvider(sessionMemoryManager)
        .systemMessageProvider((m) -> buildRouterPrompt(context))
        .build();
  }

  @Bean
  public ToolExecutor toolExecutor(
      VectorStoreService vectorStoreService,
      OllamaLanguageModel languageModel,
      WebClient webClient,
      SessionMemoryManager sessionMemoryManager) {
    return new SimpleToolExecutor(
        List.of(
            new VectorSearchTool(vectorStoreService, languageModel),
            new QuoteTool(webClient),
            new GeneralChatTool(languageModel, sessionMemoryManager),
            new UserTool(),
            new OrderDetailsTool()));
  }

  public String buildRouterPrompt(ApplicationContext context) {
    StringBuilder sb = new StringBuilder();
    sb.append("You are a strict tool router.\n\n")
        .append(
            "Your job is ONLY to select the correct tool based on the user's query and return the tool name and arguments.\n\n")
        .append("DO NOT interpret or paraphrase the user's query.\n")
        .append(
            "Use the user's exact query as-is inside the arguments, unless the tool requires extracting a specific field (e.g., username).\n\n")
        .append("Available tools:\n");

    context.getBeansOfType(ToolDefinition.class).values().stream()
        .sorted(Comparator.comparing(ToolDefinition::priority))
        .map(ToolDefinition::metadata)
        .map(ToolMetadata::toPromptFormat)
        .forEach(sb::append);

    sb.append(
        """

                Respond ONLY with a JSON object in this format:
                 {
                   "tool_call": "<tool_name>",
                   "arguments": {
                     "<arg_key>": "<EXACT value from user query>"
                   }
                 }

                Do not explain your answer.
                Do not respond in natural language.
                Do not modify or reword the input.
                """);

    return sb.toString();
  }

  public Object executor(OllamaChatModel chatModel, SimpleToolExecutor executor) throws GraphStateException {

    return AgentExecutor.builder()
            .chatModel(chatModel)
//            .tool(new UserTool(), executor)
            .build()
            .compile();
  }

}
