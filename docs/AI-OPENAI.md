# AI-OPENAI: OpenAI-compatible Chat Completions adapter

`docs/AI-OPENAI.md` describes `:ai-openai`, the HTTP adapter for `:ai-core`. It implements
`org.oncraft.ai.AiRuntime` against the OpenAI Chat Completions API and compatible gateways.
The module uses only `java.net.http.HttpClient` and the Jackson dependency already exported by
`:ai-core`; it adds no third-party HTTP, mock or inference library.

Status: adapter only. It ships no model, no API key, no retry engine and no game loop integration.

## 1. Module layout

```text
ai-openai/src/main/kotlin/org/oncraft/ai/openai/
  OpenAiConfig.kt             endpoint, timeouts, limits and key handling
  OpenAiRuntime.kt            AiRuntime, JDK HttpClient, bounded reads, SSE parser
  OpenAiRequestEncoder.kt     AiRequest -> Chat Completions JSON
  OpenAiResponseMapper.kt     non-streamed response -> AiResponse
  OpenAiStreamAccumulator.kt  SSE deltas/tool fragments -> AiResponse
  OpenAiErrorCode.kt          OpenAiException and stable error codes
  OpenAiJson.kt               internal Jackson mapper for tree nodes
```

The module depends on `:ai-core`; it does not modify `:ai-core` sources. No renderer, network
transport, scene, animation, physics or packaging code is involved.

## 2. Configuration

```kotlin
val config = OpenAiConfig(
    baseUrl = "https://api.openai.com/v1",
    model = "gpt-4.1-mini",
    apiKey = System.getenv("OPENAI_API_KEY"),
    requestTimeout = Duration.ofSeconds(60),
    connectTimeout = Duration.ofSeconds(10),
)
val runtime: AiRuntime = OpenAiRuntime(config)
```

The constructor order is `(baseUrl, apiKey, model, requestTimeout, connectTimeout, ...)`; named
arguments are recommended.

| Field | Default | Validation |
|---|---|---|
| `baseUrl` | required | `http`/`https`, host present, no query, fragment or embedded credentials |
| `apiKey` | `null` | blank is allowed only for loopback endpoints; never logged |
| `model` | required | non-blank; used when `AiRequest.model` is null |
| `requestTimeout` | 60 s | positive, at least 1 ms |
| `connectTimeout` | 10 s | positive, at least 1 ms; applied when the adapter creates the client |
| `maxResponseBytes` | 4 MiB | positive; bounds the raw response or SSE byte stream before parsing |
| `maxToolCalls` | 8 | positive; defaults to `AiToolRegistry.DEFAULT_MAX_CALLS_PER_RESPONSE` |

Construction throws `OpenAiException(INVALID_CONFIG)` for invalid values and performs no I/O.
`toString()` redacts the key. A caller-supplied `HttpClient` keeps its own connect timeout and
redirect policy; the adapter still sets the per-request timeout.

### Environment guidance

Read secrets from the environment or a local secret store; never commit them to the repository,
content files or docs:

```kotlin
val config = OpenAiConfig(
    baseUrl = System.getenv("OPENAI_BASE_URL") ?: "https://api.openai.com/v1",
    model = System.getenv("OPENAI_MODEL") ?: "gpt-4.1-mini",
    apiKey = System.getenv("OPENAI_API_KEY"),
)
```

`OPENAI_BASE_URL`, `OPENAI_API_KEY` and `OPENAI_MODEL` are conventions, not required variable
names. Tests never read these variables and never contact an external host.

### Endpoint resolution

The configured `baseUrl` is the API root. The adapter appends `/chat/completions` exactly once:

| `baseUrl` | Request endpoint |
|---|---|
| `https://api.openai.com/v1` | `https://api.openai.com/v1/chat/completions` |
| `https://api.openai.com/v1/` | `https://api.openai.com/v1/chat/completions` |
| `http://localhost:11434/v1` | `http://localhost:11434/v1/chat/completions` |
| `https://gateway.example.com/openai/v1/chat/completions` | unchanged |
| `https://host/v1?api-version=...` | rejected with `INVALID_CONFIG` |

Trailing slashes are removed before appending, so `/v1//` does not produce a double slash in the
resolved endpoint. Query strings are rejected deliberately: secrets and routing parameters must
not be smuggled through URLs, and endpoint resolution stays deterministic.

### API key rules

- Non-blank keys are sent as `Authorization: Bearer <key>`.
- A blank key is accepted for `localhost`, `127.0.0.0/8` and `::1`.
- A blank key for a remote endpoint fails with `MISSING_API_KEY` before any HTTP call.
- Keys containing control characters are rejected at construction. No message echoes the key.

## 3. Request mapping

`AiRequest.model` overrides `OpenAiConfig.model`. A blank override is rejected with
`INVALID_REQUEST`. Messages are mapped as follows:

| `AiRole` | Provider role | Fields |
|---|---|---|
| `SYSTEM` | `system` | `content`, optional `name` |
| `USER` | `user` | `content`, optional `name` |
| `ASSISTANT` | `assistant` | `content`, optional `name`, optional `tool_calls` |
| `TOOL` | `tool` | `content`, required `tool_call_id`; `name` is not emitted |

Tools are serialized without their local handlers:

```json
{"type":"function","function":{"name":"scan","description":"Scan a sector","parameters":{"type":"object"}}}
```

`parameters` is the parsed JSON object from `AiToolDefinition.jsonSchema`. Invalid JSON or a
non-object root fails with `INVALID_REQUEST` before the HTTP request is made, as do blank tool
names/descriptions. Tool handlers are local functions and are never serialized.

`temperature` and `max_tokens` are emitted only when present on `AiRequest`; no defaults are
invented. Temperature must be finite and within `0.0..2.0`; `maxTokens` must be at least 1.
Requests with no messages fail with `INVALID_REQUEST`. `stream` is omitted for `complete` and set
to `true` only for `stream`.

### Assistant tool-call history

`:ai-core`'s `AiMessage` preserves a tool result id but has no field for the assistant's original
`tool_calls`. To replay a multi-turn tool conversation through the generic `AiRequest`, use the
adapter's sidecar overloads:

```kotlin
val result = runtime.complete(
    request = request,
    assistantToolCalls = listOf(
        OpenAiAssistantToolCalls(
            assistantMessageIndex = 1, // index in request.messages
            toolCalls = listOf(AiToolCall("call_1", "scan", """{"sector":7}""")),
        ),
    ),
)
```

The indexed message must be `ASSISTANT`; indexes must be unique and in range; ids/names must be
non-blank; arguments must be a JSON object string; the count is bounded by `maxToolCalls`. The
adapter emits the provider's `assistant.tool_calls` array at that position and keeps arguments as
a JSON string.

This is a deliberate sidecar rather than a change to `:ai-core`. Note that `AiOrchestrator` does
not expose a hook for this metadata; using the adapter through the generic orchestrator is fully
supported for single-turn completions, while multi-turn tool replay needs caller-managed history
plus this sidecar. This boundary is documented rather than hidden.

### Deterministic JSON

Request bodies are built from Jackson `ObjectNode`s in a fixed insertion order: `model`,
`messages`, `tools`, `temperature`, `max_tokens`, `stream`. Message keys and tool-call keys are
also inserted in a fixed order. The same `AiRequest` and config therefore produce byte-identical
JSON. The request body contains no key and is never logged by the adapter.

## 4. Response mapping

The non-streamed path reads at most `maxResponseBytes`, rejects non-2xx statuses and parses
`choices[0]`:

| Provider JSON | `AiResponse` |
|---|---|
| `message.content` string | `content` |
| `message.content` null/missing | empty string |
| `message.content` array of text parts | text parts concatenated |
| `message.tool_calls[]` | `AiToolCall(id, function.name, function.arguments)` |
| `finish_reason` | `AiFinishReason` |

Tool-call arguments are preserved as the provider's JSON string. Missing/null/blank arguments
become `{}`. Tool calls are bounded by `maxToolCalls`. The adapter does not parse or execute
arguments; `AiToolRegistry` validates them later.

Finish reasons:

| Provider value | `AiFinishReason` |
|---|---|
| `stop` | `STOP` |
| `tool_calls`, `function_call` | `TOOL_CALLS` |
| `length` | `LENGTH` |
| `content_filter` | `CONTENT_FILTER` |
| missing/null | `TOOL_CALLS` when calls are present, otherwise `STOP` |
| unknown | `ERROR` |

A missing/empty `choices` array, a missing `message`, malformed content, malformed tool calls,
an `error` object in a 200 body, or an empty completion (no text and no tool calls) fails with
`INVALID_RESPONSE`. The adapter never returns a partially mapped response.

## 5. Streaming

`stream` sends the same request with `"stream":true` and `Accept: text/event-stream`. It parses
server-sent events:

- `data:` payloads are accumulated across lines and dispatched on a blank line;
- `event:`, `id:`, `retry:` and `: comment` lines are ignored;
- `data:[DONE]` and `data: [DONE]` both terminate the stream;
- lines split across arbitrary network reads are handled by a line reader;
- malformed `data:` JSON, an event `error` object, or an oversized stream fails with
  `INVALID_RESPONSE`.

Content deltas are passed to `onDelta` as they arrive. Tool-call fragments are assembled by
provider `index` (with id/arrival-order fallback), preserving fragment order; `function.arguments`
fragments are concatenated. The final `AiResponse` is validated by the same rules as the
non-streamed path, so `.stream(...)` returns the response `.complete(...)` would have returned.

The stream must end with `[DONE]`. An EOF before `[DONE]` is treated as an incomplete response
(`INVALID_RESPONSE`) rather than silently returning partial content. The `onDelta` callback runs
on the adapter's IO dispatcher; callers that update UI state should marshal it to the UI thread.

## 6. Error codes

All adapter failures flow through `Result.Failure` as `OpenAiException` with a stable
`OpenAiErrorCode`. HTTP status is exposed as `httpStatus` when a response was received.

| Code | When |
|---|---|
| `MISSING_API_KEY` | remote endpoint with blank key; no HTTP call |
| `INVALID_CONFIG` | bad base URL, model, timeout, body/tool limit or key characters |
| `INVALID_REQUEST` | request cannot be mapped (blank model, bad schema, tool history, sampling hints) |
| `HTTP_ERROR` | transport failure, redirect, or any non-2xx status other than 401/403/429 |
| `AUTH_ERROR` | HTTP 401 or 403 |
| `RATE_LIMITED` | HTTP 429 |
| `TIMEOUT` | connect or request timeout elapsed |
| `INVALID_RESPONSE` | empty/malformed/oversized response or incomplete SSE stream |
| `CANCELLED` | transport thread interrupted or future cancelled without coroutine cancellation |

Exception messages include the HTTP status when present, but never the API key, `Authorization`
header, request body, response body or full tool arguments. Response bodies are not copied into
messages. Coroutine cancellation follows Kotlin convention: the future is cancelled, the body is
closed, and `CancellationException` is rethrown rather than swallowed into a failure.

## 7. Timeouts, cancellation and retries

- `connectTimeout` is set on the `HttpClient` created by the adapter. A custom client owns its
  own connect timeout.
- `requestTimeout` is the JDK request timeout and the adapter's total exchange budget. For
  streaming it bounds the whole stream, including generation time; increase it for long outputs.
- Coroutine cancellation cancels the in-flight future and closes the response stream.
- There are **no automatic retries**. Retries, backoff, idempotency and budget decisions belong
  to the caller. A 429 or 5xx is reported once; the caller may choose to retry.
- Redirects are disabled so a bearer token cannot be forwarded to another host by accident.

## 8. Compatibility notes

- **OpenAI:** base `https://api.openai.com/v1`, bearer key, standard Chat Completions and SSE.
- **Azure-like gateways:** use an OpenAI-compatible gateway endpoint that accepts a bearer key
  and exposes `/chat/completions` under the configured path. Native Azure OpenAI auth
  (`api-key` header plus `api-version` query) is not implemented because this adapter rejects
  query strings and sends only `Authorization: Bearer`.
- **Ollama:** base `http://localhost:11434/v1`, blank key, model name as configured. Tool support
  depends on the Ollama version and model.
- **LM Studio:** base `http://localhost:1234/v1`, blank key or a placeholder key. The local server
  must be running and the model loaded.
- **vLLM:** base `http://host:8000/v1`; configure `apiKey` when vLLM is started with `--api-key`.
- Gateways that omit the final `[DONE]` marker are rejected; use an endpoint that follows the
  OpenAI SSE convention.
- Some gateways return `finish_reason: "stop"` together with tool calls. The adapter preserves
  `STOP`, but `AiOrchestrator` still executes the tool calls because it keys on the presence of
  tool calls, not on the finish reason.

## 9. Security

- The key is used only in the `Authorization` header and is redacted from `toString()`.
- The adapter performs no logging and no telemetry.
- Redirects are disabled; the endpoint host must match the configured URL.
- Response bodies are size-bounded before parsing and are not included in errors.
- Tool arguments are not included in adapter messages.
- HTTP is intended for loopback development endpoints. Use HTTPS for remote endpoints.

## 10. Non-goals

- Native Azure authentication, query-string API versions or deployment routing.
- Image/audio content parts, legacy `function_call` responses or provider-specific extensions.
- Token counting, model selection heuristics or prompt management.
- Automatic retries, circuit breakers, rate-limit budgets or usage accounting.
- Full JSON Schema validation (the adapter only checks that tool schemas are JSON objects).
- Running the orchestration loop; that remains `AiOrchestrator` in `:ai-core`.

## 11. Verification

```bash
.\gradlew.bat :ai-openai:test :ai-openai:check --console=plain
.\gradlew.bat :ai-core:test --console=plain
```

Tests use in-process `com.sun.net.httpserver.HttpServer` instances bound to loopback ephemeral
ports. They cover request/header serialization, model precedence and sampling omission, tool
schema validation, response and finish-reason mapping, empty/malformed/oversized bodies,
401/403/429/500 mapping, timeouts, missing keys, secret redaction, SSE content and tool-call
assembly, split reads, malformed streams, `[DONE]`, and coroutine cancellation. No test contacts
an external network or uses a real API key.
