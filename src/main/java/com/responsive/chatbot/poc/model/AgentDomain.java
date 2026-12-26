package com.responsive.chatbot.poc.model;

import com.responsive.chatbot.poc.tools.GeneralChatTool;
import com.responsive.chatbot.poc.tools.LeavePolicyTool;
import com.responsive.chatbot.poc.tools.LegalDefinitionTool;
import com.responsive.chatbot.poc.tools.OrderDetailsTool;
import com.responsive.chatbot.poc.tools.QuoteTool;
import com.responsive.chatbot.poc.tools.UserTool;
import java.util.Set;

/** Defines specialist ownership of the application tools. */
public enum AgentDomain {
  ORDERS("orders_agent", Set.of(UserTool.TOOL_NAME, OrderDetailsTool.TOOL_NAME)),
  RESEARCH("research_agent", Set.of(LeavePolicyTool.TOOL_NAME, LegalDefinitionTool.TOOL_NAME)),
  GENERAL("general_agent", Set.of(GeneralChatTool.TOOL_NAME, QuoteTool.TOOL_NAME));

  private final String nodeName;
  private final Set<String> tools;

  AgentDomain(String nodeName, Set<String> tools) {
    this.nodeName = nodeName;
    this.tools = tools;
  }

  /** Returns the specialist subgraph node name. */
  public String nodeName() {
    return nodeName;
  }

  /** Returns the tool names the specialist is permitted to request. */
  public Set<String> tools() {
    return tools;
  }
}
