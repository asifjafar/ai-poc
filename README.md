# AI chat assistant with LangGraph4j

A Java 21 and Spring Boot API that routes natural-language questions to six tools. It runs Mistral locally through Ollama, uses LangGraph4j to coordinate multi-step requests, and retrieves document passages from Qdrant.

**What did Alice order?** Answering this question takes two lookups. The first resolves Alice to a user ID. The second uses that ID to find her order. The model chooses the tools, Java performs the lookups, and the graph decides when to continue or return a result.

[Follow the order lookup](#follow-the-order-lookup) · [Explore the graph](#how-the-graph-works) · [Run locally](#run-locally) · [Review limitations](#prototype-boundaries)

## Follow the order lookup

Send a question to `POST /api/v1/chat` with this JSON body.

```json
{"query": "What did Alice order?"}
```

The table traces the expected path through the [sample data](src/main/java/com/responsive/chatbot/poc/constants/AppConstant.java). The model can choose a different route.

| Step | What happens | Output |
| --- | --- | --- |
| 1 | The router extracts the name and selects a tool. | `user_tool(username="Alice")` |
| 2 | The Java tool looks up Alice in an in-memory map. | `{"tool_call":"user_tool","result":"U001"}` |
| 3 | The graph turns the ID into the next prompt. | `Get order for userId: U001` |
| 4 | The router selects the order lookup. | `order_tool(userId="U001")` |
| 5 | The tool finds the matching order. The API returns its text directly. | `MacBook Air M2, Qty: 1, ₹99,000` |

If the name is missing from the map, the first tool returns `User not found.` and the graph stops. This keeps the second lookup dependent on a successful first result.

## How the graph works

[GraphExecutorService](src/main/java/com/responsive/chatbot/poc/service/GraphExecutorService.java) defines two nodes and two conditional edges. A new graph is compiled and invoked for each request.

```mermaid
flowchart TD
    Start([START]) --> Router["router_agent · select a tool"]
    Router -->|TOOL| Tools["tools_node · execute Java method"]
    Router -->|NO_TOOL| Finish([END])
    Tools -->|AGAIN| Router
    Tools -->|DONE| Finish
```

1. **Initialize state.** [AgentController](src/main/java/com/responsive/chatbot/poc/controller/AgentController.java) supplies the question and a memory ID. [SimpleState](src/main/java/com/responsive/chatbot/poc/model/SimpleState.java) appends updates to `messages` and keeps the latest `memoryId`.
2. **Select a tool.** [LlmAgentNode](src/main/java/com/responsive/chatbot/poc/node/LlmAgentNode.java) sends the latest message to Mistral through LangChain4j. The [router prompt](src/main/java/com/responsive/chatbot/poc/configuration/OllamaModelConfiguration.java) lists Spring tool definitions in priority order. A [guardrail](src/main/java/com/responsive/chatbot/poc/tools/ToolNameGuardRail.java) requests a retry for invalid JSON or an unknown tool name. The node adds the memory ID to the arguments.
3. **Execute the call.** [ToolsNode](src/main/java/com/responsive/chatbot/poc/node/ToolsNode.java) converts the JSON into a LangChain4j request. [SimpleToolExecutor](src/main/java/com/responsive/chatbot/poc/tools/SimpleToolExecutor.java) uses reflection to match the requested name to a Java method annotated with `@Tool`.
4. **Continue or finish.** A user ID triggers the next order prompt. If the executor reports an unknown tool and the graph can recover the question, it sends a general-chat fallback through the router. Other results end the graph. The controller returns the last message.

The graph includes a `NO_TOOL` exit, though the guardrail normally requires a tool call. Even an ordinary conversation goes through a tool.

## Six tools behind one endpoint

| Tool | Example input | Data source or action |
| --- | --- | --- |
| [user_tool](src/main/java/com/responsive/chatbot/poc/tools/UserTool.java) | What did Alice order? | Maps a name to a sample user ID |
| [order_tool](src/main/java/com/responsive/chatbot/poc/tools/OrderDetailsTool.java) | Get order for userId: U001 | Looks up a sample order by ID |
| [legal_definition_tool](src/main/java/com/responsive/chatbot/poc/tools/LegalDefinitionTool.java) | How does the General Clauses Act define a person? | Retrieves passages from the indexed PDF |
| [leave_policy_tool](src/main/java/com/responsive/chatbot/poc/tools/LeavePolicyTool.java) | Can I carry over casual leave? | Searches a policy collection that needs separate setup |
| [general_chat_tool](src/main/java/com/responsive/chatbot/poc/tools/GeneralChatTool.java) | What name did I tell you? | Builds a prompt using recent chat history |
| [quote_tool](src/main/java/com/responsive/chatbot/poc/tools/QuoteTool.java) | Give me a motivational quote. | Calls the external ZenQuotes API |

### Document retrieval and clustering

At startup, [DocumentUtil](src/main/java/com/responsive/chatbot/poc/util/DocumentUtil.java) checks for existing collections and indexes missing ones. It processes two kinds of input.

- **Legal PDF** — [PDFUtil](src/main/java/com/responsive/chatbot/poc/util/PDFUtil.java) extracts text with PDFBox and uses OpenNLP for sentence detection. The ingestion pipeline embeds segments with `nomic-embed-text`, runs Tribuo HDBSCAN clustering and stores each segment with its cluster ID in Qdrant.
- **Leave policy** — The loader splits the [sample policy](src/main/resources/leave_policy.text) into 150-character chunks with a 30-character overlap and embeds them.

At query time, [VectorStoreService](src/main/java/com/responsive/chatbot/poc/service/VectorStoreService.java) embeds the question and retrieves up to five passages by vector similarity. The selected tool includes those passages in a prompt for Mistral. Cluster IDs are stored as metadata. Retrieval currently uses vector similarity alone.

**Leave-policy setup caveat.** Startup populates `leave_policy.text`, while the leave tool searches `detailed_semantic_chunking_test.pdf`. On a fresh database, point `POLICY_COLLECTION` at `leave_policy.text` in [AppConstant](src/main/java/com/responsive/chatbot/poc/constants/AppConstant.java) before running that example, or populate the expected collection separately.

## Run locally

Install JDK 21, Ollama and Docker. Start Ollama on its default port (`11434`). If the desktop app is already serving requests, skip `ollama serve`. Otherwise run it in a separate terminal.

```bash
git clone https://github.com/asifjafar/ai-poc.git
cd ai-poc
ollama pull mistral
ollama pull nomic-embed-text
docker run -d --name ai-poc-qdrant -p 127.0.0.1:6334:6334 qdrant/qdrant
sh ./mvnw compile
sh ./mvnw spring-boot:run
```

The app needs Qdrant on gRPC port `6334` and Ollama at startup, even for the order example. Allow time for the first document ingestion. Run from the source checkout because the loaders read classpath resources as files.

Once Spring Boot starts, try the order lookup in another terminal.

```bash
curl -sS http://localhost:8080/api/v1/chat \
  -H 'Content-Type: application/json' \
  -d '{"query":"What did Alice order?"}'
```

To follow the two calls, look for `user_tool` and then `order_tool` in the application logs.

## Prototype boundaries

- **Session isolation.** Graph state lasts one invocation. General chat uses a separate [20-message in-memory window](src/main/java/com/responsive/chatbot/poc/util/SessionMemoryManager.java). The controller assigns the same ID to every request, so callers share history. Use sample data only.
- **Routing.** The order sequence is explicitly coded. Routing checks message text, and the guardrail validates the tool name without checking the full argument schema.
- **State updates.** The tool node returns the accumulated message list to an append channel. That can duplicate earlier entries. Returning only the new result would keep history compact.
- **Test coverage.** The [Spring Boot test](src/test/java/com/responsive/chatbot/poc/PocApplicationTests.java) checks context startup. Automated tests for routing, fallback and retrieval are still open work.
