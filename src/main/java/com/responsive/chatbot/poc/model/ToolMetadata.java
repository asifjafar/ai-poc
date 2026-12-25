package com.responsive.chatbot.poc.model;

import java.util.Map;

/** Describes a tool and its expected arguments for planner prompt construction. */
public record ToolMetadata(
    String name, String purpose, String usageHint, Map<String, String> arguments) {}
