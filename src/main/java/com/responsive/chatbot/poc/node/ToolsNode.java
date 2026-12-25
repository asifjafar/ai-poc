package com.responsive.chatbot.poc.node;

import com.responsive.chatbot.poc.model.SimpleState;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.tools.GeneralChatTool;
import com.responsive.chatbot.poc.tools.SimpleToolExecutor;
import java.util.HashMap;
import java.util.Map;
import org.bsc.langgraph4j.action.NodeAction;
import org.bsc.langgraph4j.state.AgentState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ToolsNode implements NodeAction<SimpleState> {
  private static final Logger log = LoggerFactory.getLogger(ToolsNode.class);
  private final SimpleToolExecutor executor;

  public ToolsNode(SimpleToolExecutor executor) {
    this.executor = executor;
  }

  @Override
  public Map<String, Object> apply(SimpleState state) {
    ToolCall call = state.pendingTool();
    int step = state.toolHistory().size() + 1;
    log.info("Executing graph step {}: {}", step, call.name());
    ToolResult result = executor.execute(call, state.memoryId());

    Map<String, Object> updates = new HashMap<>();
    updates.put(SimpleState.TOOL_HISTORY, new SimpleState.ToolExecution(step, call, result));
    updates.put(SimpleState.PENDING_TOOL, AgentState.MARK_FOR_REMOVAL);

    boolean chainOrder = result.status() == ToolResult.Status.SUCCESS && result.userId() != null;
    boolean fallback =
        result.status() == ToolResult.Status.UNKNOWN_TOOL
            && !GeneralChatTool.TOOL_NAME.equalsIgnoreCase(call.name());

    if ((chainOrder || fallback) && step >= SimpleState.MAX_TOOL_CALLS) {
      updates.put(SimpleState.STATUS, SimpleState.Status.FAILED);
      updates.put(SimpleState.FINAL_RESPONSE, "Tool execution limit reached.");
    } else if (chainOrder) {
      updates.put(SimpleState.PROMPT, "Get order for userId: " + result.userId());
      updates.put(SimpleState.STATUS, SimpleState.Status.ROUTE);
    } else if (fallback) {
      updates.put(
          SimpleState.PENDING_TOOL,
          new ToolCall(GeneralChatTool.TOOL_NAME, Map.of("query", state.query())));
      updates.put(SimpleState.STATUS, SimpleState.Status.EXECUTE);
    } else {
      updates.put(SimpleState.FINAL_RESPONSE, result.output());
      updates.put(
          SimpleState.STATUS,
          result.status() == ToolResult.Status.SUCCESS
                  || result.status() == ToolResult.Status.NOT_FOUND
              ? SimpleState.Status.COMPLETE
              : SimpleState.Status.FAILED);
    }
    return updates;
  }
}
