# AI-ONNX: local ONNX Runtime tensor/session foundation

`docs/AI-ONNX.md` describes `:ai-onnx`, a CPU-only foundation for local inference through
[ONNX Runtime for Java](https://onnxruntime.ai/docs/api/java/). It loads caller-supplied ONNX
models, exposes typed tensor I/O and runs synchronous inference.

The module is infrastructure, **not** a text LLM adapter. It contains no tokenizer, no prompt
format, no `AiRuntime` implementation, no bundled weights and no network client. A text adapter
that maps tokens to `AiRequest`/`AiResponse` is a later module built on top of this boundary.

Status: tensor/session foundation. Models are supplied by the caller at runtime.

## 1. Module layout

```text
ai-onnx/src/main/kotlin/org/oncraft/ai/onnx/
  OnnxConfig.kt          model path, thread counts, optimisation/execution mode, memory pattern
  OnnxEnvironment.kt     native environment wrapper, path/byte model loading, session ownership
  OnnxSession.kt         metadata, serialized run, native tensor conversion, close lifecycle
  OnnxTensorInfo.kt      input/output metadata (name, TensorType, shape)
  OnnxTensorValue.kt     validated dense tensor values and factories
  TensorType.kt          FLOAT, INT64, INT32, BOOL
  OnnxNativeMapping.kt   internal TensorType <-> OnnxJavaType mapping
  OnnxErrorCode.kt       stable codes and OnnxException
```

`build.gradle.kts` depends on `:core` (`Result`) and
`com.microsoft.onnxruntime:onnxruntime:1.32.0` (MIT). The runtime artifact is an
`implementation` dependency: no `ai.onnxruntime` type appears in the public API. The standard
artifact bundles the CPU execution provider and native libraries for Windows x64, Linux
x64/aarch64 and macOS x64/aarch64. It does not include CUDA, TensorRT, DirectML, OpenVINO or any
other GPU provider. The Java classes target class-file version 52, so ONNX Runtime 1.32.0 runs on
JDK 17.

## 2. Configuration

```kotlin
val config = OnnxConfig(
    modelPath = Path.of("models", "tiny.onnx"),
    intraOpThreads = 1,
    interOpThreads = 1,
    optimizationLevel = OnnxOptimizationLevel.BASIC,
    executionMode = OnnxExecutionMode.SEQUENTIAL,
    memoryPattern = true,
)
```

| Field | Default | Validation |
|---|---|---|
| `modelPath` | `null` | optional; when present it must not be blank |
| `intraOpThreads` | `1` | `>= 1`; `1` uses the calling thread instead of a pool |
| `interOpThreads` | `1` | `>= 1` |
| `optimizationLevel` | `BASIC` | `NONE`, `BASIC`, `EXTENDED`, `ALL` |
| `executionMode` | `SEQUENTIAL` | `SEQUENTIAL`, `PARALLEL` |
| `memoryPattern` | `true` | ONNX Runtime memory-pattern planning |

`modelPath` is nullable so the same options object can serve both path loading and byte loading.
Path loading without a path fails with `MODEL_NOT_FOUND`; byte loading ignores the field.

Construction performs no I/O and throws `IllegalArgumentException` for invalid values. These are
programmer errors, not inference failures and therefore do not use an `OnnxErrorCode`.

There are deliberately no provider, device, endpoint, API-key or download fields. The module is
CPU-only and offline by construction.

## 3. Loading and lifecycle

```kotlin
val environment = OnnxEnvironment.create().getOrThrow()
environment.use {
    val session = environment.load(config).getOrThrow()
    session.use {
        val output = session.run(
            mapOf("X" to OnnxTensorValue.float(listOf(1, 4), floatArrayOf(1f, 2f, 3f, 4f))),
        ).getOrThrow()
        val values = output.getValue("Y").floats()
    }
}
```

In-memory models use the second overload:

```kotlin
val session = environment.load(OnnxConfig(), modelBytes).getOrThrow()
```

### Model and session lifecycle

| Operation | Contract |
|---|---|
| `OnnxEnvironment.create()` | Returns `Result`. `NATIVE` when the native library cannot load. |
| `load(config)` / `load(config, bytes)` | Returns a new `OnnxSession`; validates metadata before returning. |
| `OnnxSession.run(...)` | Synchronous; serialized per session; returns `Result`. |
| `OnnxSession.close()` | Idempotent; waits for an in-flight `run`; native close errors are not rethrown. |
| `OnnxEnvironment.close()` | Idempotent; closes all sessions it created and blocks future loads. |

Closing a session twice is safe. Using a closed session returns `CLOSED`. Closing the environment
closes its sessions; using them afterwards also returns `CLOSED`. A session can serve any number
of sequential or concurrent `run` calls until it is closed.

### Native library lifecycle

ONNX Runtime's Java binding owns a process-wide native environment and loads its native library on
first use. This module keeps **no global mutable state of its own**: an `OnnxEnvironment` is an
explicit wrapper and all model/tensor state is per instance. The underlying native environment
lives until JVM shutdown (ORT registers its own shutdown hook); ORT 1.11+ documents
`OrtEnvironment.close()` as a no-op. The native library cannot be unloaded from a running JVM.

The runtime extracts native binaries into the JVM temporary directory on first load. First use can
therefore be slower than later calls. If extraction or loading fails (missing platform binary,
restricted temp directory, missing C++ runtime), `create()` returns `NATIVE`. Games should treat
this as recoverable and fall back to `org.oncraft.ai.DeterministicAiRuntime` or a remote adapter.

## 4. Tensor mapping

`OnnxTensorValue` is immutable: factories copy input arrays, and accessors return copies. Values
are always a flattened, row-major array; `shape` determines interpretation.

| `TensorType` | Factory | JVM carrier | ONNX element type |
|---|---|---|---|
| `FLOAT` | `OnnxTensorValue.float(shape, floats)` | `FloatArray` | `tensor(float)` |
| `INT64` | `OnnxTensorValue.int64(shape, longs)` | `LongArray` | `tensor(int64)` |
| `INT32` | `OnnxTensorValue.int32(shape, ints)` | `IntArray` | `tensor(int32)` |
| `BOOL` | `OnnxTensorValue.bool(shape, bools)` | `BooleanArray` | `tensor(bool)` |

Rules:

- every dimension is concrete and `>= 0`; `-1` is legal only in model metadata;
- the element count must equal the product of the dimensions;
- a scalar has an empty shape and one element;
- rank is at most 8 (ONNX Runtime's `MAX_DIMENSIONS`);
- shape lists and value arrays are defensive copies;
- NaN and infinite floats are **allowed**. They are legal ONNX values and validation deliberately
  does not reject them. Callers that need finite-only semantics must check before inference.

The supported set is intentionally narrow. Strings, doubles, fp16, bf16, int8/int16, sparse
tensors, sequences, maps, optionals and non-tensor values are not modelled. A model that declares
such an input/output fails to load with `INVALID_MODEL` instead of silently coercing data.

## 5. Inference contract

```kotlin
fun run(inputs: Map<String, OnnxTensorValue>): Result<Map<String, OnnxTensorValue>>
```

Validation happens before native inference, in this order:

1. session is open, otherwise `CLOSED`;
2. every supplied name is declared, otherwise `UNKNOWN_INPUT`;
3. every declared input is supplied, otherwise `MISSING_INPUT`;
4. type matches model metadata, otherwise `INVALID_INPUT`;
5. rank matches and every fixed dimension matches, otherwise `INVALID_INPUT`
   (dynamic dimensions accept any concrete size);
6. input tensor creation and native inference, otherwise `SESSION`;
7. outputs are dense tensors of a supported type and declared shape, otherwise `INVALID_OUTPUT`.

The returned map contains every declared output in stable name order. Output buffers are copied
out of native memory before the native result is released, so they remain valid after `run`
returns.

### Error codes

| Code | Meaning |
|---|---|
| `MODEL_NOT_FOUND` | No path configured, or the path is not an existing regular file |
| `INVALID_MODEL` | Model bytes are not valid ONNX, or metadata uses an unsupported value type |
| `SESSION` | Session options rejected or native inference failed after input validation |
| `INVALID_INPUT` | Input type, rank or fixed dimension differs from model metadata |
| `MISSING_INPUT` | A declared model input was not supplied |
| `UNKNOWN_INPUT` | The input map contains a name the model does not declare |
| `INVALID_OUTPUT` | An output is missing, non-dense or not a supported tensor type |
| `CLOSED` | Environment or session is already closed |
| `NATIVE` | Native library could not be loaded or initialised on this host |

`OnnxException.stableCode` is the enum name. Messages are diagnostic and must not be parsed.

## 6. Threading and determinism

- `run` is **serialized per session** by an internal lock. Concurrent callers block and execute one
  after another; they are never rejected because of concurrency.
- `intraOpThreads = 1` and `interOpThreads = 1` by default. One session therefore does not create
  a large native thread pool, but it still uses ONNX Runtime's native compute kernels.
- Parallel inference requires multiple sessions. Each session owns independent native state.
- `close` waits for an in-flight `run` to finish before releasing the native handle.
- There is no asynchronous `run`, timeout or cancellation token. The native call is synchronous;
  callers must run it off the game tick (for example on an IO dispatcher) and bound work by model
  size and input shape. Coroutine cancellation cannot interrupt a native call in progress.

A model's output is deterministic for identical bytes, inputs, runtime version, optimisation level
and thread configuration on the same platform. This module does **not** promise bit-identical
results across platforms, CPU architectures or different thread counts, and it does not run inside
deterministic game simulation. Generated output that affects save/replay must be cached and keyed
by stable inputs, as required by `docs/AI-CORE.md` §13.

## 7. Test model fixtures

Small committed models live in `ai-onnx/src/test/resources/onnx/`:

| Fixture | Purpose |
|---|---|
| `identity_float.onnx` | `float[2,3] -> float[2,3]` identity |
| `identity_dynamic.onnx` | `float[batch,3] -> float[batch,3]` dynamic dimension |
| `add_float.onnx` | two `float[2,2]` inputs, element-wise add |
| `matmul_float.onnx` | `float[2,3] x float[3,2]`, known product |
| `identity_int64.onnx` | `int64[3]` round trip |
| `identity_bool.onnx` | `bool[2]` round trip |

They were generated with the Python `onnx` helper (opset 17, IR version 8) and are a few hundred
bytes each. They contain no trained weights, no external data and no network references. The Python
toolchain is **not** required to build or test the module.

Native-run tests call `createEnvironmentOrSkip()`: when ONNX Runtime cannot load on the host, the
test is reported as skipped (JUnit assumption) instead of failing. Configuration, tensor and error
code tests never load the native library.

## 8. Provider and network policy

- CPU execution provider only. The module never calls `addCUDA`, `addTensorrt`, `addDirectML`,
  `addOpenVINO`, `addCoreML`, `addWebGPU` or any other provider registration.
- No network access, model download, telemetry opt-in or remote registry.
- No model, tokenizer or vocabulary is bundled in the repository or the module jar.
- Model paths are caller-owned files; the module does not scan directories or read configuration
  from the environment.

## 9. Limits and non-goals

- Dense tensors only, four element types, rank `<= 8`.
- Java arrays cap the element count at `Int.MAX_VALUE`; extremely large tensors are rejected by the
  JVM before ONNX Runtime sees them.
- All declared inputs must be supplied on every call; there is no default/optional value shape yet.
- Symbolic dimension **names** are not exposed; only their `-1` shape marker is preserved.
- No tokenizer, detokenizer, sampling, prompt template or text generation.
- No batching API, graph editing, training, profiling or custom-op registration.
- No GPU, DirectML, CoreML, NNAPI or WebGPU execution.
- No asynchronous or cancellable inference.
- No interpretation of model metadata beyond input/output names, shapes and types.

## 10. Roadmap

1. **Tokenizer sidecar** (`:ai-tokenizer` or a text adapter module): load a caller-supplied
   tokenizer/vocabulary, encode prompts and decode generated token ids. Keep it separate from
   tensor/session infrastructure and keep model files out of the repository.
2. **`AiRuntime` adapter**: map `AiRequest.messages` through a model-specific prompt template,
   run prefill/decode loops with `OnnxTensorValue`, and map token ids back to `AiResponse`.
   Tool calling stays prompt-driven or constrained by the adapter; `:ai-core` DTOs do not change.
3. **KV-cache and generation state**: explicit per-conversation tensors, bounded context and
   stop-token handling. This requires model-specific input/output contracts, so it belongs to the
   text adapter, not this foundation.
4. **Cancellation and timeouts**: cooperative checks between decode steps and an off-tick executor.
   A single native `run` remains non-interruptible.
5. **Deterministic output cache**: key generated text by model hash, runtime version, inputs and
   sampling parameters when it affects save/replay, per `docs/AI-CORE.md`.
6. **Optional providers**: any GPU provider requires a separate dependency, explicit opt-in,
   platform packaging and acceptance tests. It is not planned in this module.

## 11. Verification

```bash
./gradlew :ai-onnx:test :ai-onnx:check --console=plain
./gradlew :ai-core:test --console=plain
```

Tests cover configuration validation, tensor construction and defensive copies, shape/type
mismatches, metadata inspection, identity/add/matmul/int64/bool/dynamic-shape inference, path and
byte loading, missing/unknown/wrong-shape/wrong-type inputs, closed sessions, repeated close,
environment-owned session close, session reuse and serialized concurrent runs. Native tests skip
gracefully when the runtime cannot load; model/error tests always run.
