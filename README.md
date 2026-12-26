# AI chat assistant with LangGraph4j

A Java 21 and Spring Boot API that routes natural-language questions to six tools. It runs Mistral locally through Ollama, uses LangGraph4j to coordinate multi-step requests, and retrieves document passages from Qdrant.

**What did Alice order?** Answering this question takes two lookups. The first resolves Alice to a user ID. The second uses that ID to find her order. The model chooses the tools, Java performs the lookups, and typed graph state controls when to continue or return a result.

[Follow the order lookup](#follow-the-order-lookup) · [Explore the graph](#how-the-graph-works) · [Run locally](#run-locally) · [Review limitations](#prototype-boundaries)

## Document initialization and readiness

After the HTTP listener starts, the startup runner checks the bundled legal PDF and leave-policy collections in Qdrant. Existing populated collections are reused. If indexing is required, ingestion logs report the document and current stage, PDF page parsing, sentence and semantic chunk embedding, HDBSCAN clustering/classification with elapsed time and cluster counts, and Qdrant indexing progress. RAG query classification also logs the selected strategy and elapsed time.

Poll the document status endpoint while the application initializes:

```bash
curl http://localhost:8080/api/v1/status
```

The response includes `status` (`PROCESSING`, `READY`, or `FAILED`), the current `stage`, `document`, `collection`, completed and total document counts, and `processed`/`total` stage units. During parsing and chunking the units are pages; during embedding, classification and indexing they are chunks. The status endpoint remains accessible during initialization and failure.

Until both documents are ready, the chat, SSE and workflow APIs return HTTP `503 Service Unavailable`. During processing, responses include `Retry-After: 15` and the same status payload with the message “Document parsing and classification is in progress. Please try again later.” Once both collections are ready, requests proceed through the existing graph. If initialization fails, the application remains available for status inspection and rejects application requests; the logs contain the failure details. Resolve the startup error and restart the application.

The readiness health group at `http://localhost:9090/actuator/health/readiness` stays unavailable until application readiness, document processing and Qdrant health checks all pass. The liveness probe is independent of ingestion progress.

## Follow the order lookup

Send a question to `POST /api/v1/chat` with this JSON body.

```json
{"query": "What did Alice order?"}
```

The table traces the expected path through the [sample data](src/main/java/com/responsive/chatbot/poc/constants/AppConstant.java). The model can choose a different route.

| Step | What happens | Output |
| --- | --- | --- |
| 1 | The router extracts the name and selects a tool. | `user_tool(username="Alice")` |
| 2 | The Java tool looks up Alice in an in-memory map. | `ToolResult(SUCCESS, userId="U001")` |
| 3 | The planner reads the completed lookup alongside the original question. | Step 1 supplies `U001` |
| 4 | The router selects the order lookup. | `order_tool(userId="U001")` |
| 5 | The planner selects the completed order step with `{"actions":[{"tool_call":"finish","arguments":{"steps":[2]}}]}`. The API returns its full output. | `MacBook Air M2, Qty: 1, ₹99,000` |

If the name is missing from the map, the first tool returns `User not found.` and the planner can select that result. This keeps the second lookup dependent on a successful first result.

## How the graph works

[GraphExecutorService](src/main/java/com/responsive/chatbot/poc/service/GraphExecutorService.java) composes the supervisor, three domain-specific LangGraph4j subgraphs, the optional human approval node, and the shared execution node. The supervisor proposes one or more independent tool calls or selects final results. The specialist reviews the proposed call using a scoped Spring AI prompt and the same conversation and execution history. Java validates that the specialist can only request its registered domain tools.

```mermaid
flowchart TD
    Start([START]) --> Supervisor["Supervisor · router_agent"]
    Supervisor -->|Independent batch| ParallelPlan[Parallel specialist reviews]
    ParallelPlan -->|Validated batch| ParallelTools[Parallel tool execution]
    ParallelPlan -->|Invalid batch| Finish
    ParallelTools -->|Joined results| Supervisor
    ParallelTools -->|Failure| Finish
    Supervisor -->|Single order tool| Orders[Orders specialist subgraph]
    Supervisor -->|Document tools| Research[Research specialist subgraph]
    Supervisor -->|Chat or quotes| General[General specialist subgraph]
    Orders --> Gate{Human-reviewed workflow?}
    Research --> Gate
    General --> Gate
    Gate -->|Yes| Approval[Pause for approval]
    Gate -->|No| Tools[Shared tool execution]
    Approval -->|Approved| Tools
    Approval -->|Rejected| Finish([END])
    Tools --> Supervisor
    Supervisor -->|Finish or failure| Finish
```

| Specialist | Permitted tools |
| --- | --- |
| Orders | `user_tool`, `order_tool` |
| Research | `leave_policy_tool`, `legal_definition_tool` |
| General | `general_chat_tool`, `quote_tool` |

[SpecialistAgentNode](src/main/java/com/responsive/chatbot/poc/node/SpecialistAgentNode.java) confirms or refines the supervisor's proposal. A single-tool action follows its specialist subgraph and shared execution node. Parallel rounds run the same domain-scoped specialist checks and shared tool executor on independent branch snapshots. Compound questions can move between domains as results become available. The four-tool-call budget and single-use approval checkpoints apply across specialists. Local Mistral or Azure OpenAI supplies both the supervisor and specialist planning calls. Each specialist action adds a model call and can retry once if the action is invalid.

### Structured graph state

[SimpleState](src/main/java/com/responsive/chatbot/poc/model/SimpleState.java) defines a separate channel for each workflow value.

| Channel | Type | Merge behavior |
| --- | --- | --- |
| `query` | String | Original user question |
| `memoryId` | String | Conversation UUID from the application |
| `conversationHistory` | List of conversation messages | Snapshot of recent exchanges captured at the start of the turn |
| `pendingTool` | [ToolCall](src/main/java/com/responsive/chatbot/poc/model/ToolCall.java) | Replace with the next validated tool request; remove after execution |
| `pendingBatch` | List of ToolCall records | Replace with the current independent round, then remove after execution |
| `toolHistory` | List of ToolExecution records | Append numbered call/result records in supervisor plan order |
| `status` | ROUTE, EXECUTE, PARALLEL, COMPLETE, FAILED, REJECTED | Replace with the next workflow state |
| `finalResponse` | String | Set the terminal API response |

A `ToolCall` contains the tool name and immutable string arguments. A [ToolResult](src/main/java/com/responsive/chatbot/poc/model/ToolResult.java) contains a typed outcome (`SUCCESS`, `NOT_FOUND`, `UNKNOWN_TOOL`, or `FAILED`), output text and an optional resolved user ID. The graph uses these outcome fields and status values to select edges.

1. **Initialize.** [AgentController](src/main/java/com/responsive/chatbot/poc/controller/AgentController.java) supplies the original question and memory ID. The graph starts in `ROUTE` with empty tool history.
2. **Select a tool.** [LlmAgentNode](src/main/java/com/responsive/chatbot/poc/node/LlmAgentNode.java) sends the original question, remaining tool budget and numbered execution history to Mistral. Each observation includes the tool, arguments, outcome and the first 1,000 characters of its output. [ToolNameGuardRail](src/main/java/com/responsive/chatbot/poc/tools/ToolNameGuardRail.java) requests retries for malformed JSON, invalid tool names or a missing arguments object. Spring AI converts the response into a typed decision containing one or more actions. Java validates domain ownership, dependencies, the tool budget and final arguments. Session identity comes from the application.
3. **Execute a tool or batch.** [ToolsNode](src/main/java/com/responsive/chatbot/poc/node/ToolsNode.java) passes the typed request and the graph's session ID to [SimpleToolExecutor](src/main/java/com/responsive/chatbot/poc/tools/SimpleToolExecutor.java). The executor uses the tool's annotated Java method and returns an explicit result. The node appends the invocation to history and clears the pending request. Parallel rounds use the review and execution nodes described below.
4. **Continue or finish.** Every successful or missing lookup returns control to the planner. It can request another tool with arguments derived from the question and observed results, or return `{"actions":[{"tool_call":"finish","arguments":{"steps":[2]}}]}` to select a completed step. For a compound request, `{"actions":[{"tool_call":"finish","arguments":{"steps":[3,4]}}]}` returns both full outputs in the selected order, separated by a blank line. Generated answer text is never substituted for the stored outputs.

The executor handles an unknown tool in the serial path by attempting general chat with the original question. Repeated or dependent tool plans receive a correction turn. Invalid result selections and calls beyond the four-tool budget terminate with a controlled failure.

### Parallel agent execution

The supervisor can propose several independent, read-only tool calls in one `PlannerDecision`. [ParallelToolPlan](src/main/java/com/responsive/chatbot/poc/tools/ParallelToolPlan.java) checks that every call is distinct, fits the remaining budget and has its required dependencies available from the original question, conversation or completed history. A missing user ID must be resolved in an earlier round before an order lookup can run.

```mermaid
flowchart TD
    A[Supervisor: independent actions] --> B[parallel_plan]
    B --> C[Specialist review: assignment 1]
    B --> D[Specialist review: assignment 2]
    C --> J{Validate joined plan}
    D --> J
    J -->|Valid| E[parallel_tools]
    J -->|Invalid| F([END - failure])
    E --> G[Run tool 1]
    E --> H[Run tool 2]
    G --> I[Join results in plan order]
    H --> I
    I -->|Successful or missing results| A
    I -->|Failed result| F
```

[ParallelAgentService](src/main/java/com/responsive/chatbot/poc/service/ParallelAgentService.java) implements dynamic fan-out/fan-in inside the two LangGraph4j graph nodes. Each assignment is reviewed by its domain specialist using an independent state snapshot; the specialist must confirm the assigned tool and arguments. Only after every review passes the joined validation does the tool execution phase begin. Independent calls may belong to the same domain or different domains. The bounded worker pool and one shared deadline per phase limit concurrency and resource use. Results retain the supervisor's order rather than completion order, so step numbers and final answer selection stay deterministic.

For “What did Alice and Bob order?”, the expected configuration is:

| Round | Parallel calls | Result step IDs |
| --- | --- | --- |
| 1 | Resolve Alice and Bob concurrently | 1, 2 |
| 2 | Retrieve orders using the resolved IDs concurrently | 3, 4 |
| Finish | Select steps 3 and 4 | Both order outputs |

The total budget remains four tool calls per turn. A single action uses the existing specialist subgraph. Human-reviewed workflows permit exactly one proposed action per checkpoint and require individual approval before execution, preserving the checkpoint API. Both ordinary chat and SSE use parallel execution; SSE publishes the joined `parallel_plan` and `parallel_tools` node updates. A failed review prevents the batch from running. Tool failures are collected in plan order and terminate the turn without recording a completed conversation. Timeout, cancellation and saturated queues are handled with bounded cancellation/failure outcomes; in-flight provider requests may take time to stop.

| Setting | Default |
| --- | --- |
| `app.agents.parallel-workers` | `2` |
| `app.agents.parallel-queue-capacity` | `16` |
| `app.agents.parallel-timeout` | `5m` per phase |

Actual concurrency and latency also depend on the selected model provider. Ollama may serialize inference, while independent non-model work can still overlap.

## Conversations and session isolation

The plain-text `POST /api/v1/chat` response includes an `X-Conversation-Id` header. Omit that header to start a new conversation. Send the returned UUID on following requests to maintain context. For example:

```bash
curl -i -H 'Content-Type: application/json' \
  -d '{"query":"My name is Alice"}' http://localhost:8080/api/v1/chat
curl -H 'Content-Type: application/json' -H 'X-Conversation-Id: <returned UUID>' \
  -d '{"query":"What is my name?"}' http://localhost:8080/api/v1/chat
```

Spring AI's conversation memory retains the last 20 messages in an atomic JSON file per conversation under `app.memory.directory` (default `./conversations`, excluded from Git). Each graph turn snapshots recent complete exchanges, limited to 4,000 characters and 1,000 characters per message, for both the planner and chat tool. Only completed questions and final answers are appended, including specialized tool workflows. Failed and rejected turns are excluded.

The checkpointed workflow API accepts the same optional conversation header at creation and returns the conversation UUID in its response. Subsequent workflow inspection and decisions require the matching header. A different conversation receives HTTP 404. Existing checkpoints created before this change use their workflow UUID as the conversation UUID. A paused workflow retains its original conversation snapshot even if another turn completes before approval.

This local prototype treats UUIDs as capability identifiers. Keep them private. The memory repository and workflow locks are intended for a single application instance. Workflow checkpoints and conversation files are separate stores, so an application failure between saving the terminal checkpoint and the conversation turn can leave the final exchange absent from conversation memory.

## Streaming chat with Server-Sent Events (SSE)

Use `POST /api/v1/chat/stream` to receive live LangGraph4j progress followed by the terminal answer. The request body and optional `X-Conversation-Id` header are the same as the plain-text chat endpoint. The response is `text/event-stream` and includes the conversation ID header.

```bash
curl -N -i -H 'Accept: text/event-stream' \
  -H 'Content-Type: application/json' \
  -d '{"query":"What did Alice order?"}' \
  http://localhost:8080/api/v1/chat/stream
```

| SSE event | JSON data |
| --- | --- |
| `started` | `conversationId`, identifying the conversation |
| `progress` | Completed graph node, graph status and `completedToolCalls` |
| `answer` | Final `response`, `status` and `completedToolCalls` |
| `error` | User-facing message and graph status when available |

The server sends `:keep-alive` SSE comments during long model calls. An `answer` or `error` event closes the stream. A timeout or disconnect closes an incomplete stream without an answer. Invalid requests receive HTTP 400, and excess concurrent streams receive HTTP 503 before SSE begins. A client should distinguish an unfinished stream from a completed answer and avoid automatically replaying requests.

[ChatStreamingService](src/main/java/com/responsive/chatbot/poc/service/ChatStreamingService.java) uses Spring MVC `SseEmitter` and a bounded pool of workers to consume the existing `CompiledGraph.stream(...)` output. Each event exposes only the node's progress metadata, while the final selected tool output (including verified RAG citations) is delivered intact as an answer event. Model tokens and intermediate drafts are buffered inside their respective nodes until the graph can select a terminal response. The ordinary chat and human-approval endpoints remain available.

The streaming and ordinary chat paths share the same session lock and completed-turn memory persistence. Disconnects or timeouts request cancellation of the active graph and interrupt its worker, including a worker waiting for the conversation lock. In-flight provider calls may take time to stop. A completed graph may already have persisted its answer when the connection closes.

| Setting | Default |
| --- | --- |
| `app.streaming.max-connections` | `4` |
| `app.streaming.timeout` | `10m` |
| `app.streaming.heartbeat-interval` | `15s` |

For browser clients, use `fetch()` with a POST request and read the response body incrementally using an SSE parser. The built-in `EventSource` API only supports GET. Save the conversation ID from the `started` event or the response header for subsequent turns. See [LangGraph4j streaming](https://langgraph4j.github.io/langgraph4j/1.9/core/core-library/) and [Spring MVC asynchronous requests](https://docs.spring.io/spring-framework/reference/6.2/web/webmvc/mvc-ann-async.html).

## Checkpointed workflows and human approval

The normal `POST /api/v1/chat` endpoint remains available. Use the workflow API to review each tool invocation before it runs.

| Request | Purpose |
| --- | --- |
| `POST /api/v1/workflows` with `{"query":"What did Alice order?"}` | Starts an isolated, checkpointed workflow |
| `GET /api/v1/workflows/{workflowId}` | Reads its latest saved checkpoint |
| `POST /api/v1/workflows/{workflowId}/decision` with `{"checkpointId":"<latest ID>","approved":true}` | Approves the pending tool and resumes the graph |
| Same decision endpoint with `"approved":false` | Rejects the pending tool and ends the workflow |

Each response contains the workflow ID, conversation ID, checkpoint ID, status, pending tool and its arguments (when awaiting approval), response text (when terminal), and completed tool count. The graph pauses before the approval node. A decision applies only to the checkpoint returned to the reviewer. Stale or duplicate decisions return HTTP 409, and unknown workflow IDs return HTTP 404. After approving a user lookup, the next order lookup requires a separate approval.

LangGraph4j's filesystem saver stores checkpoints under the configurable `app.workflow.checkpoint-dir` directory (default `./checkpoints`, ignored by Git). Keep that directory across application restarts to resume pending approvals. Use a private directory because it contains questions, tool arguments and results. This local prototype uses random workflow UUIDs and process-local locks. It is intended for a single application instance and local access. An interruption during active execution is reported as interrupted; the API only resumes explicit approval pauses, avoiding automatic replay of potentially completed tool calls.

## Six tools behind one endpoint

| Tool | Example input | Data source or action |
| --- | --- | --- |
| [user_tool](src/main/java/com/responsive/chatbot/poc/tools/UserTool.java) | What did Alice order? | Maps a name to a sample user ID |
| [order_tool](src/main/java/com/responsive/chatbot/poc/tools/OrderDetailsTool.java) | Get order for userId: U001 | Looks up a sample order by ID |
| [legal_definition_tool](src/main/java/com/responsive/chatbot/poc/tools/LegalDefinitionTool.java) | How does the General Clauses Act define a person? | Retrieves passages from the indexed PDF |
| [leave_policy_tool](src/main/java/com/responsive/chatbot/poc/tools/LeavePolicyTool.java) | Can I carry over casual leave? | Retrieves passages from the indexed sample policy |
| [general_chat_tool](src/main/java/com/responsive/chatbot/poc/tools/GeneralChatTool.java) | What name did I tell you? | Builds a prompt using recent chat history |
| [quote_tool](src/main/java/com/responsive/chatbot/poc/tools/QuoteTool.java) | Give me a motivational quote. | Calls the external ZenQuotes API |

### Semantic chunking and hybrid retrieval

[DocumentUtil](src/main/java/com/responsive/chatbot/poc/util/DocumentUtil.java) indexes the bundled legal PDF and leave-policy text at startup.

```mermaid
flowchart TD
    A[Document] --> B[OpenNLP sentence detection]
    B --> C[Embed sentences]
    C --> D[Split at semantic boundaries]
    D --> E[Embed completed chunks]
    E --> F[HDBSCAN clustering]
    F --> G[(Qdrant: chunk and cluster ID)]
    H[User question] --> I[Embed query]
    I --> J[Top 5 vector matches]
    G --> J
    J --> K[Find non-noise cluster IDs]
    K --> L[Filtered vector search]
    G --> L
    J --> M[Dense candidates]
    L --> M
    H --> P[BM25 keyword search]
    G --> P
    M --> Q[Reciprocal rank fusion]
    P --> Q
    Q --> R[Mistral relevance reranking]
    R --> N[Agentic RAG relevance evaluation]
```

[SemanticChunker](src/main/java/com/responsive/chatbot/poc/util/SemanticChunker.java) embeds adjacent sentences with `nomic-embed-text` and compares their cosine similarity. A similarity below 0.65 starts a new chunk. Each chunk is capped at six sentences and 1,800 characters. Very long individual sentences are split into bounded pieces. Sentence order is preserved, and chunk boundaries contain no random choices.

The finished chunks are embedded again so each vector represents its full passage. Tribuo HDBSCAN groups those vectors using cosine distance, a minimum cluster size of three and two nearest neighbors. The assigned training labels are stored with the original chunk in Qdrant. Noise (label 0) remains searchable by vector similarity.

#### Hybrid search and reranking

[VectorStoreService](src/main/java/com/responsive/chatbot/poc/service/VectorStoreService.java) retrieves and ranks passages in three stages.

1. **Candidate retrieval.** Dense search returns five global cosine matches and up to three additional matches from relevant non-noise clusters. Cluster matches must be within 0.15 of the best global cosine score. Independently, [Bm25Search](src/main/java/com/responsive/chatbot/poc/service/Bm25Search.java) ranks the collection by exact query terms, using term frequency, inverse document frequency and document-length normalization (k1 = 1.2, b = 0.75). It returns up to eight keyword matches. Case-insensitive Unicode word/number tokenization preserves exact terms such as section numbers and legal definitions.
2. **Reciprocal rank fusion (RRF).** Merge the two ordered result lists by stable passage ID. Each passage receives a score of the sum of 1 / (60 + rank) across the lists in which it appears. This combines the dense and lexical rankings without requiring cosine and BM25 scores to share a scale. Forward up to 12 unique candidates.
3. **Listwise LLM reranking.** [PassageReranker](src/main/java/com/responsive/chatbot/poc/service/PassageReranker.java) sends the query and numbered candidate passages to the local Mistral model. The model ranks the passages by relevance and returns JSON containing their IDs. The application validates that each candidate ID occurs exactly once, then sends up to eight of the original passages to the relevance evaluator. Invalid rankings or failed inference fall back to RRF order.

For example, a query such as `What does section 3 say about an affidavit?` can benefit from both dense retrieval for related provisions and keyword matching for the exact term "affidavit" and section number. Fusion brings those results together and reranking prioritizes passages that address the full query.

If one retrieval branch fails, the other can still supply candidates. If neither returns passages, the agentic retrieval loop can try a rewritten query. The reranker uses the selected Spring AI chat client with a bounded response. It reuses the installed Mistral model and adds one model call when at least two candidates are present.

#### Retrieval performance and bounded parallel execution

Dense and keyword retrieval use independent bounded worker pools and run concurrently. Fusion waits for both branches within a shared deadline. If either branch fails, times out or has a full worker queue, the available branch still contributes results. Reranking runs in its own bounded worker pool with a timeout and falls back to the original fusion order. Ranking can be disabled through configuration.

```mermaid
flowchart TD
    A[Query] --> B[Dense search and cluster expansion]
    A --> C[Cached BM25 inverted index]
    B --> D[Reciprocal rank fusion]
    C --> D
    D --> E{Reranking available within deadline?}
    E -->|Yes| F[Reranked passages]
    E -->|No| G[Fused passages]
```

The first keyword request for a collection loads its text payloads through Qdrant's paginated scroll API and builds an immutable inverted index. It precomputes document frequencies and BM25 term weights. Warm requests score only postings matching the query terms. Concurrent refreshes for the same collection share one index build. The index refreshes lazily after its TTL, so external changes can take up to that interval to appear in keyword results. The bundled, small collections are intended to be mostly immutable. Larger or frequently updated corpora may benefit from a persisted inverted index or native sparse vectors.

Configuration in `application.properties` controls the following defaults.

| Property suffix under `app.retrieval` | Default |
| --- | --- |
| `branch-timeout` | 20 seconds shared between both retrieval branches |
| `qdrant-timeout` | 5 seconds per RPC |
| `keyword-index-ttl` | 5 minutes |
| `rerank-timeout` | 45 seconds |
| `branch-workers` | 2 per branch |
| `rerank-workers` | 1 |
| `queue-capacity` | 16 per worker pool |
| `rerank-enabled` | true |

Retrieval logs report candidate counts and duration separately from reranking. A local benchmark of 30 warm requests against 329 legal passages with a fixed local query embedding and deterministic reranking yielded a median of 12.37 ms before and 5.41 ms after, with p95 of 18.46 ms and 7.29 ms respectively. The eight resulting passage IDs and fusion scores matched in the measured query. These timings exclude live model inference and depend on local hardware and workload.

The retrieval settings and model ranking are initial heuristics. Their impact on answer quality and latency needs evaluation on representative questions.

#### Adaptive Agentic RAG workflow

Both document tools invoke an independent, nested LangGraph4j workflow in [AgenticRagService](src/main/java/com/responsive/chatbot/poc/service/AgenticRagService.java). [RagState](src/main/java/com/responsive/chatbot/poc/model/RagState.java) tracks the original question, collection, retrieval strategy, focused queries, a temporary hypothetical document, retrieval round budget, attempted queries, selected evidence, draft claims, verification feedback and final result. The main tool graph controls which document tool to invoke.

```mermaid
flowchart TD
    A([START]) --> K[Classify question]
    K -->|Simple| B[Cluster-aware dense retrieval]
    K -->|Exact terms or uncertain| H[Hybrid retrieval and reranking]
    K -->|Compound| M[Multi-query hybrid retrieval and reranking]
    K -->|Indirect or conceptual| Y[Generate hypothetical document]
    Y -->|Valid| Z[HyDE dense and original hybrid retrieval]
    Y -->|Invalid or unavailable| H
    Z --> C
    B --> C[Evaluate evidence against original question]
    H --> C
    M --> C
    C -->|Sufficient evidence| D[Generate draft claims]
    C -->|Dense insufficient, budget remains| H
    C -->|Hybrid, multi-query or HyDE insufficient, budget remains| E[Rewrite search query]
    C -->|Budget exhausted| F([END - insufficient evidence])
    E -->|New query| H
    E -->|Repeated query| F
    D -->|Valid references| V[Verify grounding and completeness]
    D -->|Invalid or empty draft| R{Recovery budget}
    V -->|All claims supported and complete| G([END - verified answer])
    V -->|Unsupported, contradicted, or incomplete| R
    V -->|Invalid review or provider failure| X([END - failure])
    R -->|Regeneration available| D
    R -->|Dense, retrieval budget remains| H
    R -->|Hybrid, multi-query or HyDE, retrieval budget remains| E
    R -->|Budget exhausted| F
```

| Strategy | Intended use | Retrieval |
| --- | --- | --- |
| `DENSE` | One straightforward semantic information need | Cluster-aware vector search, without keyword search or LLM reranking |
| `HYBRID` | Exact terms, section numbers, definitions, or ambiguous questions | Dense and BM25 retrieval, reciprocal rank fusion and optional reranking |
| `MULTI_QUERY` | Compound questions and comparisons | Original question plus up to two distinct focused queries, parallel dense/BM25 branches, shared reciprocal rank fusion and one optional rerank against the original question |
| `HYDE` | Abstract or indirectly phrased questions where document terminology may differ from the user wording | Embed a hypothetical document and fuse its dense matches with the original dense and BM25 results, then optionally rerank against the original question |

The selected Spring AI chat model classifies each document question once. A malformed classification or classifier failure falls back to hybrid retrieval. Multi-query and HyDE branches use the existing bounded retrieval pools and share one retrieval deadline; the fused passages are deduplicated by stable passage ID before reranking.

All four paths evaluate evidence against the original question. Insufficient dense results escalate to hybrid retrieval using the same question. Insufficient hybrid, multi-query or HyDE results trigger a focused rewrite when the retrieval budget permits, retaining previously selected evidence. Rewrites always use hybrid retrieval and cannot repeat an already attempted query.

Each document tool call permits at most three retrieval rounds, two rewrites and five real search query executions (three in the initial multi-query round and up to two subsequent hybrid queries). A HyDE round adds one hypothetical-document dense branch and uses the same retrieval round budget. The evaluator sees up to 12 unique passages and can select up to eight. Generation and grounding verification use the selected evidence. If the evidence stays insufficient, the workflow returns a missing-evidence result. Malformed evaluator or rewrite responses return an explicit failure. Local Mistral and Azure OpenAI use the same workflow.

For example, a compound question about sick leave entitlement and maternity leave can begin with multi-query retrieval to gather evidence for both parts. A question about a particular section of the General Clauses Act can begin with hybrid retrieval to preserve exact terminology.

#### HyDE (Hypothetical Document Embeddings)

HyDE helps bridge the vocabulary gap between a user's question and the wording of indexed documents. The adaptive classifier can select it for a conceptual or indirectly phrased question, such as “What if I cannot work because I am unwell?” The hypothetical-document generator produces a short, speculative passage using likely policy terminology, which can improve semantic matching with genuine document passages. See the [original HyDE paper by Gao et al.](https://aclanthology.org/2023.acl-long.99/).

```mermaid
flowchart TD
    Q[Original question] --> H[generate_hypothetical]
    Q --> D[Original dense search]
    Q --> K[Original BM25 search]
    H -->|Valid passage| E[Embed hypothetical passage]
    H -->|Invalid or unavailable| F[Use original hybrid retrieval]
    E --> V[Cluster-aware Qdrant dense search]
    D --> R[Reciprocal rank fusion]
    K --> R
    V --> R
    R --> S[Optional reranking against original question]
    F --> S
    S --> T[Real passages for relevance and grounding]
```

[AgenticRagService](src/main/java/com/responsive/chatbot/poc/service/AgenticRagService.java) generates one typed `RagOutput.HypotheticalDocument` of at most 1,200 characters. Blank, overlong, question-echoing or malformed output falls back to ordinary hybrid retrieval within the same round. A valid synthetic passage is embedded by the same Spring AI embedding model used for document ingestion. [VectorStoreService](src/main/java/com/responsive/chatbot/poc/service/VectorStoreService.java) runs the additional cluster-aware dense search in parallel with the original query's dense and BM25 searches. All rankings share the existing branch deadline, are deduplicated and fused by stored passage ID, and are optionally reranked once against the original query. If the additional branch fails or finds no matches, the original hybrid searches remain available.

The synthetic passage is only a retrieval input and is cleared from graph state after retrieval. It is never indexed, added to evidence, passed to the answer or grounding prompts, cited, or persisted as a conversation answer. Existing Self-RAG relevance, source citation and grounding validation operate on real Qdrant passages. An insufficient HyDE round triggers the usual hybrid query rewrite if the retrieval budget permits. Each document tool call can generate at most one hypothetical document, and no new collection or dependency is required.

HyDE adds a model call and an embedding search, so retrieval quality and latency depend on the model, corpus and question. It is selected adaptively rather than applied to every query.

#### Self-RAG and hallucination detection

After relevance evaluation, answer generation produces a typed draft of [CitedClaim](src/main/java/com/responsive/chatbot/poc/model/CitedClaim.java) records. Java validates the cited evidence IDs before any draft is eligible for verification. A separate LangGraph4j `verify` node asks the selected chat model to review each claim against its own cited passages and assess whether the supported claims together answer the entire original question.

| Verdict | Meaning | Workflow action |
| --- | --- | --- |
| `SUPPORTED` | Cited passages establish the complete claim | Accept only if every claim is supported and the answer is complete |
| `UNSUPPORTED` | Evidence does not establish the claim in full | Regenerate with grounding feedback or retrieve additional evidence |
| `CONTRADICTED` | Claim conflicts with the evidence | Regenerate with grounding feedback or retrieve additional evidence |

The reviewer must return exactly one valid verdict per draft claim ID and a boolean completeness judgment. Missing, duplicate or unknown IDs, invalid verdicts, malformed reviewer output or a reviewer error fail closed. The original draft is returned with sources only after verification succeeds. The reviewer does not rewrite answer text itself.

An invalid, empty, ungrounded or incomplete draft can be regenerated once against the current evidence. If it still cannot be verified, the workflow uses the remaining adaptive retrieval budget (dense-to-hybrid escalation or a feedback-directed hybrid query rewrite). Each document tool invocation permits a maximum of three retrieval rounds and two generation attempts per round, for at most six generation attempts and six verification calls. If recovery is exhausted, return an explicit missing-evidence result instead of an unverified draft.

Grounding verification is a separate model call using the same configured provider. It reduces the risk of hallucinations such as an incorrect leave entitlement, invented section number, or omitted policy exception, while adding inference latency. Verdicts are model judgments and can be wrong; the workflow does not establish factual correctness beyond the retrieved evidence.

#### Semantic caching of verified document answers

[RAG semantic cache](src/main/java/com/responsive/chatbot/poc/service/RagSemanticCache.java) runs before the nested retrieval workflow for both document tools. Entries are scoped to the graph-owned conversation UUID and document collection. The cache stores only successful document answers that passed the existing relevance, citation and grounding workflow.

```mermaid
flowchart TD
    Q[Resolved document tool query] --> E{Exact normalized query hit?}
    E -->|Yes| A[Return cached verified answer and citations]
    E -->|No| V[Embed question with bounded retrieval workers]
    V --> C{High similarity and matching constraints?}
    C -->|Yes| M[Structured question equivalence review]
    M -->|Equivalent and entry current| A
    M -->|Rejected or unavailable| R[Adaptive Agentic RAG workflow]
    C -->|No or unavailable| R
    R -->|Verified success| S[Store answer with expiry]
    S --> F[Return answer and citations]
    R -->|Failure or missing evidence| F
```

An exact hit avoids embedding, retrieval and all nested RAG model calls. For an approximate hit, Java compares normalized query embeddings using cosine similarity, checks that numeric identifiers and explicit condition or negation terms match, and requests one structured `CacheEquivalence` judgment from the selected chat model. The reviewer must confirm that each question fully answers the other in scope and intent. A mismatch, ambiguous reference, unavailable embedding, invalid review or expired entry falls through to the regular RAG workflow. The original supervisor and specialist calls still run, and general chat, order, user and quote tools do not use this cache.

Entries are held in a bounded process-local least-recently-used map. Expiry is measured from successful generation and is not refreshed by hits. Failed or insufficient-evidence results are not stored. If an embedding is unavailable but RAG succeeds, the result can be reused by exact matching only. The application invalidates a collection's entries before and after an ingestion write and bypasses caching during active collection updates. A generation counter prevents an in-flight computation from repopulating an invalidated generation. External Qdrant changes are not automatically detected, so expiry or an application restart limits the lifetime of stale entries. No cache content is written to disk or Qdrant.

| Setting | Default |
| --- | --- |
| `app.cache.semantic.enabled` | `true` |
| `app.cache.semantic.max-entries` | `128` globally |
| `app.cache.semantic.ttl` | `5m` |
| `app.cache.semantic.similarity-threshold` | `0.95` |

Similarity thresholds and model equivalence judgments are heuristics. A semantic lookup adds an embedding call and may add a model review, while a confirmed hit skips the more expensive retrieval, reranking, evaluation and grounded answer generation. Its impact on accuracy, latency and inference cost depends on the corpus and model.

#### Structured LLM outputs with Spring AI

All model-driven graph decisions now use the shared [StructuredModelClient](src/main/java/com/responsive/chatbot/poc/service/StructuredModelClient.java). Spring AI's `ChatClient.call().entity(new BeanOutputConverter<>(type, mapper))` generates JSON Schema instructions from Java records and converts each completion directly to the corresponding response type. The same client retains the existing Ollama and Azure OpenAI JSON object modes, response budgets and opt-in prompt logging.

| Model call | Response type |
| --- | --- |
| Supervisor planning | `PlannerDecision` with `PlannerAction` records |
| Specialist planning | `PlannerAction` |
| Adaptive strategy selection | `RagOutput.StrategySelection` |
| Hypothetical document generation | `RagOutput.HypotheticalDocument` |
| Semantic cache equivalence review | `RagOutput.CacheEquivalence` |
| Passage reranking | `RagOutput.Ranking` |
| Relevance evaluation | `RagOutput.RelevanceGrade` |
| Query rewriting | `RagOutput.QueryRewrite` |
| Answer generation | `RagOutput.AnswerDraft` with `CitedClaim` records |
| Grounding review | `RagOutput.GroundingReview` with `ClaimVerdict` records |

The shared converter uses strict Jackson deserialization to reject invalid types, unknown fields, duplicate JSON keys and trailing tokens. Java continues to validate allowed tools and specialist boundaries, required tool arguments, tool history, passage and claim IDs, unique rankings, query budgets and citation references after conversion. Conversion failures follow the existing bounded planner retries, hybrid and reranking fallbacks, draft recovery and fail-closed verification paths. The free-text general chat tool continues to use the standard ChatClient content response.

Spring AI's converter provides schema-guided conversion, which remains dependent on the model producing valid responses. It does not require a provider-specific native JSON Schema mode. See the [Spring AI structured output converter documentation](https://docs.spring.io/spring-ai/reference/1.1/api/chatclient.html).

#### Structured retrieval and source citations

PDF ingestion extracts each physical page separately before semantic chunking. Every Qdrant passage stores its source filename, one-based chunk index, cluster ID and physical PDF page number when available. Plain-text policy passages use their filename and chunk index. Pages are PDF viewer positions, which can differ from printed page labels.

[RetrievedChunk](src/main/java/com/responsive/chatbot/poc/model/RetrievedChunk.java) carries that provenance together with a collection-scoped passage ID and available dense, BM25 and reciprocal rank fusion scores. Missing branch scores are null. Fusion, reranking and the relevance loop preserve the original passage identity, even if passages on different pages have identical text.

The answer model returns structured claims with supporting evidence IDs. [CitationRenderer](src/main/java/com/responsive/chatbot/poc/service/CitationRenderer.java) validates that each claim references at least one selected passage and that all references exist. After grounding verification passes, Java assigns citation numbers and renders the source list from stored metadata. For example, a supported statement may appear as “The definition includes the specified term. [1]” followed by “[1] document.pdf, PDF page 3, chunk 12”. The API continues to return text. Citation numbering is local to each document tool response. The citation integrity checks preserve provenance, and the separate grounding review assesses whether each statement is supported.

**Collection migration.** Startup indexes new `legal_clauses_semantic_v2` and `leave_policy_semantic_v2` collections with source metadata. The older v1 collections remain available. First startup after upgrading requires local embeddings and Qdrant to rebuild chunks. Both document tools automatically use the v2 collections.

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

The app needs Qdrant on gRPC port `6334` and Ollama at startup, even for the order example. Allow time for the first document ingestion and use `/api/v1/status` to monitor readiness. Run from the source checkout because the loaders read classpath resources as files.

Once Spring Boot starts, try the order lookup in another terminal.

```bash
curl -sS http://localhost:8080/api/v1/chat \
  -H 'Content-Type: application/json' \
  -d '{"query":"What did Alice order?"}'
```

To follow the two calls, look for `user_tool` and then `order_tool` in the application logs.

## Observability

Spring Boot Actuator exposes management endpoints on a separate loopback-only port (default 9090). Local Qdrant health checks verify that both document collections are available, with a two-second deadline. Prometheus can scrape the exported Micrometer metrics.

| Endpoint | Purpose |
| --- | --- |
| [Health](http://localhost:9090/actuator/health) | Application, document processing and Qdrant status |
| [Readiness](http://localhost:9090/actuator/health/readiness) | Accepts traffic only after document initialization and Qdrant health |
| [Liveness](http://localhost:9090/actuator/health/liveness) | Application liveness independent of ingestion |
| [Metrics](http://localhost:9090/actuator/metrics) | Available Micrometer metric names |
| [Prometheus](http://localhost:9090/actuator/prometheus) | Prometheus exposition |
| [Info](http://localhost:9090/actuator/info) | Application information |

Application-specific metric families:

| Metric | Measurement |
| --- | --- |
| `app.ai.graph.execution` | Synchronous graph duration and outcome |
| `app.ai.agent.execution` | Supervisor and specialist planning duration and outcome |
| `app.ai.agent.parallel.execution` | Parallel review and execution phase durations and outcomes |
| `app.ai.agent.parallel.batch.size` | Size of each independent action round |
| `app.ai.agent.parallel.fallbacks` | Rejected, timed-out or failed branch counters |
| `app.ai.tool.execution` | Tool execution duration and structured outcome |
| `app.ai.streaming.connections` | Chat stream completion, failure, timeout, disconnect, cancellation, shutdown and capacity rejection counts |
| `app.ai.graph.tool.calls` | Number of completed tool calls per terminal graph or workflow |
| `app.ai.workflow.execution` | Start/resume duration and resulting status |
| `app.ai.workflow.decisions` | Approved/rejected human decisions |
| `app.ai.retrieval.execution` | End-to-end retrieval duration by strategy |
| `app.ai.retrieval.stage` | Dense, HyDE dense, cache embedding, keyword and reranking worker execution time |
| `app.ai.retrieval.fallbacks` | Retrieval branch, timeout and fallback events |
| `app.ai.retrieval.index` | BM25 cache builds and hits |
| `app.ai.retrieval.passages` | Dense, HyDE dense, keyword and returned passage counts |
| `app.ai.rag.execution` and `app.ai.rag.stage` | Agentic RAG workflow and node durations |
| `app.ai.rag.attempts` and `app.ai.rag.evaluation` | Retrieval/rewrite counts and evidence sufficiency |
| `app.ai.rag.strategy.selected`, `app.ai.rag.strategy.executions`, `app.ai.rag.strategy.fallbacks` | Classified routes, executed strategies and fallback outcomes |
| `app.ai.rag.hyde.generation` | Hypothetical document generation success and failure |
| `app.ai.rag.cache.lookups` | Exact hits, semantic hits, misses and bypasses |
| `app.ai.rag.cache.events` | Embedding and equivalence outcomes, stores, evictions and collection invalidation |
| `app.ai.rag.generation` | Draft attempts and invalid or empty drafts |
| `app.ai.rag.grounding`, `app.ai.rag.grounding.claims` | Verification outcomes and individual claim verdicts |
| `app.ai.rag.grounding.recovery` | Regeneration, retrieval and abstention outcomes |

Spring AI also exposes native `gen_ai.client.operation`, `gen_ai.client.token.usage` (when the provider reports token usage), and `spring.ai.chat.client` metrics. Actuator provides HTTP, JVM and process metrics. Application metrics use bounded stage and outcome labels; prompts, tool arguments, responses, workflow IDs and conversation IDs are excluded from metric labels. Content observation logging is disabled by default. No external tracing exporter or Prometheus server is required for local inspection.

### LLM and tool content logging

Activate the `ai-debug` profile for local debugging. It works with either provider.

```bash
SPRING_PROFILES_ACTIVE=ai-debug sh ./mvnw spring-boot:run
# Azure OpenAI chat with the same debug logging
SPRING_PROFILES_ACTIVE=azure,ai-debug sh ./mvnw spring-boot:run
```

The shared ChatClient advisor logs every synchronous model request's system, user and conversation messages and its returned completions, finish reasons and any model tool calls. Each request/response pair has an interaction ID. The tool executor logs the proposed arguments, actual invocation arguments and structured result under a separate tool interaction ID. These logs are opt-in at DEBUG level and may contain private conversation or document content. Credentials and provider request headers are excluded, and content is not added to metric tags.

## Prototype boundaries

- **Session isolation.** Graph state lasts one invocation. Completed turns share a persistent [20-message Spring AI memory window](src/main/java/com/responsive/chatbot/poc/configuration/ModelConfiguration.java). Requests without a conversation ID create an isolated conversation. The local API relies on UUID capabilities; authenticated multi-user access is future work.
- **Routing.** Mistral chooses each next action within a four-tool budget. Planning quality depends on model output and the available history preview. Tool argument validation currently checks the required string parameter for each tool.
- **Test coverage.** The [Spring Boot test](src/test/java/com/responsive/chatbot/poc/PocApplicationTests.java) checks context startup. Automated tests for routing, fallback and retrieval are still open work.


## Spring AI model providers

Spring AI handles planning, passage reranking, answer generation and embeddings. The default provider is local Ollama, with Mistral for chat and nomic-embed-text for embeddings. LangGraph4j orchestrates tools. Spring AI also supplies tool callbacks, assistant messages and conversation memory. The graph owns tool execution and passes the application session in ToolContext. Native float vectors flow from Spring AI embeddings into clustering and Qdrant.

Run with JDK 21 using `sh ./mvnw spring-boot:run`. Local services must be available at Ollama port 11434 and Qdrant gRPC port 6334.

To switch chat inference to an Azure OpenAI deployment in Microsoft Foundry, use the existing [azure profile](src/main/resources/application-azure.properties). The TODO markers identify the settings you need to supply.

```bash
export AZURE_OPENAI_ENDPOINT='https://your-resource.openai.azure.com'
export AZURE_OPENAI_DEPLOYMENT='your-chat-deployment-name'
# Set AZURE_OPENAI_API_KEY securely in the environment.
SPRING_PROFILES_ACTIVE=azure sh ./mvnw spring-boot:run
```

Use the resource endpoint and deployment name shown in Foundry for an Azure OpenAI chat deployment. Choose a deployment that supports JSON mode and the configured temperature and token limits. Planning, specialist agents, reranking, relevance grading, rewriting and answer generation use that deployment by default; per-role overrides are described below. Structured calls use Spring AI entity conversion together with Azure's JSON object response format. Normal chat remains free-text.

Embeddings continue through local nomic-embed-text so existing collections remain compatible. To eliminate the local Ollama dependency entirely, configure a separate Azure embedding deployment, switch the embedding provider, and rebuild the vector collections under new names. Vectors from different embedding models must not be mixed even if their dimensions match.

See [Microsoft Foundry JSON mode](https://learn.microsoft.com/en-us/azure/foundry/openai/how-to/json-mode).

Dependencies upgraded in this migration include Spring Boot 3.5.16, Spring AI 1.1.8, LangGraph4j 1.9.15, Qdrant Java client 1.21.0 and PDFBox 2.0.37. The build retains Java 21 and the Spring Boot 3.5 compatibility line.

Local planning uses JSON mode, a 4,096-token context and up to 512 generated tokens for supervisor decisions or 256 for specialist actions. Answer generation uses an 8,192-token context and up to 1,024 generated tokens. Azure uses the configured deployment with the same supervisor and specialist response budgets.

### Per-role model routing

Optional overrides select a model within the active chat provider; they do not switch providers. For Ollama, values are model names available locally. For Azure OpenAI, values are deployment names in the configured resource.

- `APP_MODEL_ROUTING_PLANNING`: planner and supervisor.
- `APP_MODEL_ROUTING_CLASSIFICATION`: structured decisions and classifications.
- `APP_MODEL_ROUTING_GENERATION`: answers, general chat, hypothetical documents and query rewrites.
- `APP_MODEL_ROUTING_VERIFICATION`: answer grounding checks.

- An unset or blank override uses the provider's configured default. The corresponding properties are `app.model-routing.planning`, `.classification`, `.generation`, and `.verification`. Structured roles require models that support the existing JSON response mode. Embeddings are unaffected.