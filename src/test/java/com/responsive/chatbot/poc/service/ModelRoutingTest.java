package com.responsive.chatbot.poc.service;

import static org.junit.jupiter.api.Assertions.*;

class ModelRoutingTest {
    @org.junit.jupiter.api.Test
    void routesStructuredBudgetsByRole() {
        var env = new org.springframework.mock.env.MockEnvironment();
        env.setProperty("spring.ai.model.chat", "ollama");
        env.setProperty("app.model-routing.planning", "planner");
        env.setProperty("app.model-routing.classification", "classifier");
        env.setProperty("app.model-routing.generation", "generator");
        env.setProperty("app.model-routing.verification", "verifier");
        var client = new StructuredModelClient(null, env);
        assertEquals("planner", modelFor(client, StructuredModelClient.Budget.PLANNER));
        assertEquals("planner", modelFor(client, StructuredModelClient.Budget.SUPERVISOR));
        assertEquals("classifier", modelFor(client, StructuredModelClient.Budget.DECISION));
        assertEquals("generator", modelFor(client, StructuredModelClient.Budget.ANSWER));
        assertEquals("generator", modelFor(client, StructuredModelClient.Budget.SHORT_GENERATION));
        assertEquals("verifier", modelFor(client, StructuredModelClient.Budget.VERIFICATION));
    }

    @org.junit.jupiter.api.Test
    void usesAzureDeploymentsAndFallsBackForBlankRoles() {
        var env = new org.springframework.mock.env.MockEnvironment();
        env.setProperty("spring.ai.model.chat", "azure-openai");
        env.setProperty("app.model-routing.generation", "  deployment-b  ");
        env.setProperty("app.model-routing.planning", " ");
        var routing = new ModelRouting(env);
        assertNull(routing.options(ModelRouting.Role.PLANNING));
        var options = (org.springframework.ai.azure.openai.AzureOpenAiChatOptions) routing.options(ModelRouting.Role.GENERATION);
        assertEquals("deployment-b", options.getDeploymentName());
        var client = new StructuredModelClient(null, env);
        var structured = (org.springframework.ai.azure.openai.AzureOpenAiChatOptions) org.springframework.test.util.ReflectionTestUtils.invokeMethod(client, "options", StructuredModelClient.Budget.ANSWER);
        assertEquals("deployment-b", structured.getDeploymentName());
        assertEquals(1024, structured.getMaxTokens());
        assertNotNull(structured.getResponseFormat());
    }

    @org.junit.jupiter.api.Test
    void routesGeneralChatGeneration() {
        var env = new org.springframework.mock.env.MockEnvironment();
        env.setProperty("spring.ai.model.chat", "ollama");
        env.setProperty("app.model-routing.generation", "chat-model");
        var model = org.mockito.Mockito.mock(org.springframework.ai.chat.model.ChatModel.class);
        var response = new org.springframework.ai.chat.model.ChatResponse(java.util.List.of(new org.springframework.ai.chat.model.Generation(new org.springframework.ai.chat.messages.AssistantMessage("ok"))));
        org.mockito.Mockito.when(model.call(org.mockito.Mockito.any(org.springframework.ai.chat.prompt.Prompt.class))).thenReturn(response);
        var client = org.springframework.ai.chat.client.ChatClient.create(model);
        var tool = new com.responsive.chatbot.poc.tools.GeneralChatTool(client, new ModelRouting(env));
        tool.search("hello", new org.springframework.ai.chat.model.ToolContext(java.util.Map.of()));
        var captor = org.mockito.ArgumentCaptor.forClass(org.springframework.ai.chat.prompt.Prompt.class);
        org.mockito.Mockito.verify(model).call(captor.capture());
        assertEquals("chat-model", captor.getValue().getOptions().getModel());
    }

    private String modelFor(StructuredModelClient client, StructuredModelClient.Budget budget) {
        org.springframework.ai.chat.prompt.ChatOptions options = org.springframework.test.util.ReflectionTestUtils.invokeMethod(client, "options", budget);
        return options.getModel();
    }
}