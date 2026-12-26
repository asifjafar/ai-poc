package com.responsive.chatbot.poc.service;

import java.util.Locale;

import org.springframework.ai.azure.openai.AzureOpenAiChatOptions;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class ModelRouting {
    public enum Role {PLANNING, CLASSIFICATION, GENERATION, VERIFICATION}

    private final Environment environment;

    public ModelRouting(Environment environment) {
        this.environment = environment;
    }

    public String model(Role role) {
        String value = environment.getProperty("app.model-routing." + role.name().toLowerCase(Locale.ROOT));
        return value == null || value.isBlank() ? null : value.trim();
    }

    public boolean isOllama() {
        return "ollama".equals(environment.getProperty("spring.ai.model.chat"));
    }

    public ChatOptions options(Role role) {
        String model = model(role);
        if (model == null) return null;
        if (isOllama()) return OllamaChatOptions.builder().model(model).build();
        if ("azure-openai".equals(environment.getProperty("spring.ai.model.chat")))
            return AzureOpenAiChatOptions.builder().deploymentName(model).build();
        throw new IllegalStateException("Model routing supports Ollama and Azure OpenAI");
    }
}
