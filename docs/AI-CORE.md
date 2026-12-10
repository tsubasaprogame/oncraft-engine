# AI-CORE: Model-Agnostic AI Runtime Foundation

`docs/AI-CORE.md` describes `:ai-core`, the engine-side foundation for LLM/NPC/GM features. It is a
pure Kotlin/JVM module that depends on `:core` and Jackson only. It ships **no model**, **no HTTP
client**, and **no native inference runtime**.

Status: foundation only. Concrete providers live in future adapter modules.

## 1. Goals

- Typed, provider-neutral requests, messages, responses and tool calls.
- A deterministic conversation builder with a bounded history and token budget.
- A validated local tool registry with allowlisting, bounded arguments and iteration limits.
- A deterministic tool-calling loop that validates before side effects.
- A rule-based offline fallback so the game remains playable without a model.
- A stable boundary for later HTTP/local-inference adapters.

## 2. Module layout

```text
ai-core/src/main/kotlin/org/oncraft/ai/
  AiRole.kt                  SYSTEM, USER, ASSISTANT, TOOL
  AiMessage.kt               role/content/name/toolCallId
  AiTool.kt                  AiToolDefinition, AiToolCall, AiToolHandler
  AiRequest.kt               model/messages/tools/temperature/maxTokens
  AiResponse.kt              content/toolCalls/finishReason
  AiRuntime.kt               complete + optional stream boundary
  AiJson.kt                  Jackson codec for DTOs
  AiConversation.kt          bounded history, deterministic truncation, toRequest
  AiToolRegistry.kt          registration, allowlist, schema/argument checks, execution
  AiOrchestrator.kt          tool-calling loop
  DeterministicAiRuntime.kt  offline rule-based fallback
  AiErrorCode.kt             stable failure codes and AiException
```

The module has no Compose, LWJGL, socket, filesystem, process or native dependency.

## 3. Runtime boundary

```kotlin
interface AiRuntime {
    suspend fun complete(request: AiRequest): Result<AiResponse>

    suspend fun stream(
        request: AiRequest,
        onDelta: (String) -> Unit,
    ): Result<AiResponse>
}
```

`complete` performs one completion. `stream` has a safe default: it calls `complete` once and emits
the final content once. Adapters may override it with true incremental streaming.

A runtime implementation owns its transport/inference timeout, retry policy and cancellation.
`:ai-core` does not read a clock and does not impose wall-clock timeouts; the caller decides them.

## 4. Core model

```kotlin
enum class AiRole { SYSTEM, USER, ASSISTANT, TOOL }

data class AiMessage(
    val role: AiRole,
    val content: String = "",
    val name: String? = null,
    val toolCallId: String? = null,
)

data class AiToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String = "{}",
)

data class AiToolDefinition(
    val name: String,
    val description: String,
    val jsonSchema: String,
    val handler: suspend (Map<String, JsonNode>) -> Result<JsonNode>,
)

data class AiRequest(
    val model: String? = null,
    val messages: List<AiMessage> = emptyList(),
    val tools: List<AiToolDefinition> = emptyList(),
    val temperature: Double? = null,
    val maxTokens: Int? = null,
)

data class AiResponse(
    val content: String = "",
    val toolCalls: List<AiToolCall> = emptyList(),
    val finishReason: AiFinishReason = AiFinishReason.STOP,
)
```

`AiFinishReason` is `STOP`, `TOOL_CALLS`, `LENGTH`, `CONTENT_FILTER` or `ERROR`. Adapters map
provider-specific values to these names.

Tool handlers are local code and are **never serialized**. A definition decoded from JSON has an
unbound handler; invoking it directly fails with `TOOL_HANDLER_UNAVAILABLE`, and the registry
reports `TOOL_HANDLER_FAILED` with the original failure as its cause. Re-bind executable tools
locally before registering them.

## 5. Conversation and truncation

`AiConversation` stores the system prompt separately and a mutable history. `toRequest(...)`
produces:

1. the system message first (omitted when blank);
2. retained history in insertion order;
3. the requested tool schemas and sampling hints.

Bounds:

- `maxHistoryMessages` (default 32) caps history by message count.
- `maxEstimatedTokens` (default 4096) caps the estimated input budget.

Truncation is deterministic:

- drop the oldest whole messages until the budget fits;
- always preserve the newest retained message;
- remove a leading orphan `TOOL` message whose assistant tool-call parent was dropped;
- fail with `CONVERSATION_TOO_LARGE` if the system prompt or the newest message alone cannot fit.

`AiTokenEstimator` is a stable heuristic, not a model tokenizer: four Unicode code points per token
(rounded up) plus four tokens of overhead per message. It is used only for local truncation.

`messages()` returns the retained history **without** the system prompt. `toRequest()` includes it.

## 6. Tool registry

`AiToolRegistry` validates at registration time:

- non-blank name matching `[A-Za-z0-9_-]{1,64}`;
- non-blank description;
- `jsonSchema` is a JSON object;
- optional allowlist membership;
- duplicate names across the registry.

Registration is atomic: if any tool in `registerAll` is invalid, none are added.

Execution validates:

- raw arguments are a JSON object;
- raw arguments stay under `maxArgumentBytes` (default 16 KiB);
- required properties are present;
- declared top-level property types match (`object`, `array`, `string`, `number`, `integer`,
  `boolean`, `null`).

Unknown JSON Schema keywords are ignored rather than emulated. This is intentionally not a full
JSON Schema implementation.

`validateCalls` checks the per-response cap (default 8), blank ids/names, duplicate ids and unknown
tools. Handler failures and exceptions become `TOOL_HANDLER_FAILED`; coroutine cancellation is
rethrown.

## 7. Tool-calling loop

`AiOrchestrator.run(conversation, ...)`:

```text
for iteration in 1..maxIterations:
    request = conversation.toRequest(tools = registry.definitions(), ...)
    response = runtime.complete(request)
    if response.finishReason == TOOL_CALLS and response.toolCalls is empty:
        fail INVALID_RESPONSE
    if response.toolCalls is empty:
        append ASSISTANT response
        return response
    validate all tool calls
    if this is the final iteration:
        fail ITERATION_LIMIT without executing calls
    execute all calls in response order
    append one ASSISTANT message and one TOOL message per call
```

The final allowed iteration deliberately does **not** execute more tools. This makes the loop bound
meaningful: `maxIterations` is the maximum number of model completions, and a model that keeps
requesting tools fails with `ITERATION_LIMIT` instead of causing unbounded side effects.

A whole batch is executed successfully before the transcript is mutated. If a handler fails, the
conversation keeps its previous state. Earlier successful tools in the same batch may still have
side effects; tools should be idempotent or guarded by the caller.

## 8. Deterministic fallback

`DeterministicAiRuntime` is the offline path. It uses ordered rules over the trimmed, lower-cased
last user message and never opens a socket, reads a clock or uses RNG.

Default rules:

| Rule | Trigger | Response |
|---|---|---|
| `ready` | blank/missing user text | `Ready, captain.` |
| `help` | `help`, `what can you do`, `commands`, `tools` | fixed help text; lists tool names in request order |
| `status` | `status`, `systems`, `report` | `All systems nominal.` |
| `greeting` | `hello`, `hi`, `hey`, `greetings` | `Hello, captain.` |
| fallback | anything else | `Acknowledged.` |

Single-word keywords match whole words (`this` does not trigger `hi`). Inject a custom rule list
with `DeterministicAiRuntime(rules)` for game-specific dialogue.

The fallback is not a substitute for a model. It keeps basic onboard-computer interactions
available when no adapter is configured or the network/local model is unavailable.

## 9. JSON and HTTP boundary

`AiJson` provides `encode/decode` for messages, tool calls, tool definitions, requests and
responses. The mapper ignores unknown fields, omits nulls and orders map keys.

Tool definitions are decoded manually as metadata with an unbound handler. Never construct a
handler from untrusted JSON. Concrete adapters must translate provider JSON into these DTOs; they
must not leak provider types into `:ai-core`.

## 10. Safety

- **Allowlist:** `AiToolRegistry(allowlist = setOf(...))` restricts registration to curated tools.
- **Bounded arguments:** `maxArgumentBytes` and the top-level schema check apply before handlers.
- **Bounded calls:** `maxCallsPerResponse` and `AiOrchestrator.maxIterations` cap work.
- **No default dangerous tools:** the module ships no shell, filesystem, network or process tool.
  Tools must be registered explicitly by the caller.
- **No secrets in prompts:** `DEFAULT_SYSTEM_PROMPT` contains only static instructions. Do not put
  API keys, tokens or user secrets into system prompts.
- **Caller-owned timeouts:** adapters enforce request timeouts and cancellation; the core loop has
  no wall clock.
- **No autonomous world mutation:** the model can only affect the world through registered tool
  handlers. The engine remains the authority for game state.

## 11. Adapter roadmap

Future modules implement `AiRuntime` and keep provider details out of the engine:

### `:ai-openai` — OpenAI-compatible HTTP

- Implement `complete` and real `stream` against a configurable OpenAI-compatible base URL.
- Read API keys from `AppConfig`/environment; never log or serialize them.
- Map provider tool calls, finish reasons and usage into `AiToolCall`/`AiResponse`.
- Enforce connect/read timeouts, cancellation and bounded retries.
- Tests use a fake `AiRuntime` or a local in-process stub; no live network in CI.

### `:ai-onnx` — local ONNX Runtime

The CPU-only tensor/session foundation already exists in `:ai-onnx` (see `docs/AI-ONNX.md`): it
loads caller-supplied ONNX models, validates typed tensors and runs serialized synchronous
inference. It is not yet an `AiRuntime`.

- Build a text adapter on top of `:ai-onnx`: load a user-supplied tokenizer/vocabulary; do not
  download or bundle weights.
- Map generation output to `AiResponse`; tool calling may be prompt-driven or constrained.
- Keep native inference off the deterministic game loop; expose cooperative cancellation and
  caller-owned timeouts in the adapter.
- No network access.

### `:ai-llama` — llama.cpp

- Bind a user-supplied GGUF model; do not bundle or download weights.
- Respect context limits, stop tokens and cancellation.
- Map tool-call output to the same DTOs; keep llama.cpp types out of `:ai-core`.
- No network access.

All adapters should reuse the same conformance tests: request capture, tool-call mapping, failure
mapping, no secrets in logs, deterministic fake responses and no real network in tests.

## 12. Non-goals

- Bundling, downloading or training a model.
- Fine-tuning, evaluation or prompt optimization.
- A network client or API key management inside `:ai-core`.
- Autonomous world mutation outside explicitly registered tools.
- Calling a model from the deterministic game loop.
- Replacing `:world-engine` NPC utility AI or `:combat-model` NPC brains.
- Full JSON Schema validation or provider-specific tool protocols.

## 13. Determinism and replay

`:ai-core` itself uses no wall clock, `Random`, `HashMap` iteration or parallel streams in
deterministic paths. `DeterministicAiRuntime` is repeatable for identical requests.

Concrete model adapters are inherently nondeterministic. Per
`docs/TD-BACKLOG-LLM-GM.md`, generated output must be cached and keyed by stable inputs when it
affects save/replay state. The core loop does not promise that a remote or local model returns the
same tokens twice.

## 14. Verification

```bash
.\gradlew.bat :ai-core:test :ai-core:check --console=plain
```

Tests cover:

- conversation system prompt/order/count/token truncation/orphan cleanup/determinism;
- registry duplicate/unknown/allowlist/schema/argument/type/handler failures;
- orchestrator one/two calls, iteration limit, handler failure, invalid arguments, unknown tools,
  duplicate/missing ids and runtime failure propagation;
- deterministic fallback responses, repeatability and whole-word matching;
- fake runtime request capture, default streaming and failure behavior;
- Jackson round-trips for messages, tool calls, definitions, requests and responses.
