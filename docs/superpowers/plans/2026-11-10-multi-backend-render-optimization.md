# Unified Rust + wgpu Rendering and Measured Optimization Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task in the current session; do not delegate tasks to subagents. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Заменить стратегию шести независимых тонких клиентов одним Rust + wgpu клиентом с native и WASM-сборками, сохранив текущие DX12/OpenGL как рабочие эталоны до доказанного protocol, functional, visual и performance parity. Поверх единого renderer foundation развивать оптимизацию, PBR, анимацию, освещение, VFX, terrain/water/vegetation, streaming, temporal technologies и RT-ready scene descriptions без зависимости домена от графического API.

**Architecture:** JVM-домен и `render-bridge` остаются источником версионированного `RenderSnapshot`. Rust workspace разделён на protocol, API-независимый client-core, единый wgpu-renderer и два небольших platform shell: native TCP/winit и browser WebSocket/wasm-bindgen. DX12, Vulkan и OpenGL выбираются внутри native shell; WebGPU и WebGL2 — при создании browser instance. Игровых правил в Rust нет; renderer владеет только визуальными данными, GPU-ресурсами, качеством и диагностикой.

**Tech Stack:** Kotlin/JDK 21, Gradle и существующий JSON Lines `RENDER_SCHEMA_VERSION=1`; Rust stable с зафиксированным `Cargo.lock`, wgpu 30.x, WGSL/naga, serde/serde_json, glam, winit, wasm-bindgen/wasm-pack; существующий Node.js WebSocket↔TCP adapter и небольшой Vite shell без TypeScript renderer-а; Python 3 для сцен, captures и отчётов; glTF 2.0/GLB, KTX2/Basis, BC7/BC6H; RenderDoc, PIX, Radeon GPU Profiler, browser GPU tools и wgpu validation/error scopes.

## Global Constraints

- Не менять домен, игровые тики, save/replay и `RENDER_SCHEMA_VERSION=1` ради перехода. Новое поле DTO требует отдельной совместимой спецификации и default-значения.
- Сохранять `:render-lwjgl` и `render-dx12` рабочими до завершения parity gates. Их нельзя удалить сразу после появления первого треугольника в Rust.
- Создаётся **один renderer source tree**, а не Rust-копии отдельных DX12/Vulkan/GL/WebGPU/WebGL2 renderer-ов. Platform shell содержит только окно/canvas, транспорт, ввод, audio и запуск event loop.
- Получаются два распространяемых пакета — native executable и WASM package. Это один исходный клиент, но не один бинарный файл для всех ОС.
- `wgpu` 30.x фиксируется через workspace dependency и `Cargo.lock`; обновление major/minor версии выполняется отдельным изменением с полной матрицей, а не вместе с новым эффектом.
- Основные native backend-ы на RX 9070 XT — DX12 и Vulkan. OpenGL 3.3+ остаётся downlevel/best-effort fallback; его ограничения записываются честно.
- DirectX 11 не входит в основную дорожную карту: текущий `wgpu` его не предоставляет. Отдельный legacy DX11 возможен только после самостоятельного ADR с доказанной аппаратной потребностью и не блокирует единый клиент.
- WebGPU является основным browser path. WebGL2 — явно урезанный fallback без обязательного compute culling, indirect rendering и vendor technologies.
- Общий renderer не использует `wgpu-hal`, unsafe native handles и vendor extensions в baseline. Такая интеграция допускается только в изолированном optional native extension после отдельной спецификации.
- Ray query/RT в `wgpu` считается experimental и не становится production-зависимостью. Raster shadows/GI/reflections обязаны работать без RT.
- Не добавлять OpenCL, HIP или ROCm в игровой render pipeline. Для GPU-вычислений используются WGSL compute shaders там, где backend их поддерживает; HIP/ROCm остаются вне игры.
- Не обещать автоматический прирост от Rust, wgpu, Vulkan, compute, indirect, mesh shaders, async compute, upscaler или frame generation. Кандидат принимается только после same-session A/B на идентичной видимой сцене.
- Сгенерированные кадры не засчитываются как ускорение исходного рендера. Rendered FPS, presented FPS, input latency и артефакты записываются раздельно.
- FSR, DLSS, RTX и другие SDK — optional technology adapters. Их бинарные файлы, лицензии и redistribution terms не наследуют автоматически лицензию проекта.
- Никаких произвольно загружаемых DLL и удалённого исполнения кода. Адаптеры подключаются при сборке, выбираются строгим локальным manifest и имеют явный fallback.
- Один эксперимент меняет одну независимую вещь: metrics, culling, batching, memory reuse, LOD, shader path, submission, upscaler или RT.
- Не выбирать deferred, forward+, clustered, bindless, virtual texturing или GPU-driven rendering как обязательную архитектуру заранее. Сначала простой forward baseline и измерения.
- Все lighting/post вычисления выполняются в линейном цвете. Base color/emissive декодируются из sRGB, normal/roughness/metallic/AO/data остаются linear; output transform выполняется один раз.
- Исходные ассеты и детерминированный offline build с content hashes сохраняются. Runtime не исправляет ошибки экспорта молча.
- Quality presets `Low/Medium/High/Ultra/Custom` независимы от backend-а и разрешаются через capabilities в документированный `ResolvedQualityProfile`.
- Визуальные RNG, particles, destruction debris и streaming order не влияют на gameplay RNG, physics, save/replay или hit testing.
- Для animated/skinned/morphed/destructed objects сохраняются current/previous transforms и актуальные bounds.
- Задачи 11–16 — отдельные вертикальные срезы с собственной спецификацией перед кодом. Космический forward baseline нельзя отключать ради surface demo.
- Автоматические тесты проверяют операции, видимые наборы, очереди, lifetime и схему отчёта; абсолютный FPS не является детерминированным CI-тестом.
- Сравнения фиксируют commit, snapshot/seed, камеру, видимую плотность, render/display resolution, VSync/present, warm-up, длительность, GPU/driver и resolved quality.
- Каждый запуск выбирает high-performance adapter и записывает фактический GPU. Нельзя молча сравнивать RX 9070 XT с integrated graphics или software adapter.
- Использовать чередующиеся B→C, C→B пары, медиану и разброс. Не повторять прогоны только ради красивого числа.
- Во время GPU-замера не компилировать проект и не запускать второй GPU benchmark. Использовать уникальный loopback-порт, ограничение времени и p95-защиту.
- После проверок остановить только созданные сценарием процессы, выполнить `./gradlew.bat --stop`, проверить `jps -l`, порты и отсутствие native/Node/browser test processes.
- Визуальные claims подтверждать просмотром кадров: geometry, depth, blending, русский текст, resize, sky seam, ghosting, disocclusion, UI и temporal stability.
- Не трогать параллельные UI-изменения и чужие worktrees. Визуальный эталон UI — `ui-web/prototypes/city-command-center-v8.html`.
- Перед каждым коммитом stage только файлы задачи, запустить узкие проверки и `git diff --check`; начиная с Task 3 также `cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check`. `target/`, WASM output, saves, reports, SDK binaries и кэши в Git не добавлять.

---

## 0. Проверенная отправная точка

| Область | Существующая база | Роль после перехода |
|---|---|---|
| Ядро и транспорт | `:render-api`, `:render-bridge`, DTO, JSON Lines loopback TCP, schema v1, commands/ACK, headless GameLoop | Неизменный источник gameplay state и commands |
| OpenGL | `:render-lwjgl`, OpenGL 3.3 Core, GPU timers, instancing, LOD, layered sky, overlays и audio | Рабочий fallback и визуальный/функциональный эталон |
| DirectX 12 | `render-dx12`, C++17, SPACE/PLANET/FACILITY, combat, XAudio2, layered sky, instancing и acceptance scripts | Reference client для captures, commands и A/B |
| Web transport | `ui-web/server/runtime-server.mjs`, loopback WebSocket↔TCP | Общий транспорт WASM shell после согласования message limits |
| Современный контент | GLB Earth и layered procedural sky, текущие asset/sky sources | Исходные ассеты для parity, не объект безусловного удаления |
| Rust | Rust workspace в репозитории отсутствует | Создаётся с protocol tests, а не с параллельных renderer-ов |

До новой оптимизации закрываются известные baseline-проблемы:

1. `render-dx12/tests/live_interactions.py` ожидает внешний ACK `COMPLETE_LANDING`, хотя клиент сам вызывает `completePendingLanding()`.
2. Пустой `activities` требует отдельного regression capture: наблюдался чёрный экран с кнопкой `1` при проходящем synthetic scenario.
3. Старые 3000/272 FPS не переносятся на merged main как свежий результат: условия и видимая нагрузка различались.

## 1. Целевая схема

```text
Kotlin Domain / GameLoop
          │
          ▼
   :render-bridge ─────────────── loopback TCP / JSON Lines
          │                                      │
          │                                      ▼
          │                         oncraft-native (winit + TCP)
          │                                      │
          │                         client-core + wgpu-renderer
          │                                      │
          │                         DX12 / Vulkan / OpenGL
          │
          └── ui-web/server/runtime-server.mjs
                         │ loopback WebSocket
                         ▼
                  oncraft-web (WASM)
                         │
                  client-core + wgpu-renderer
                         │
                  WebGPU / WebGL2

Существующие render-dx12 и :render-lwjgl остаются рядом только как
reference/fallback до завершения Task 7, Task 8 и финальной acceptance matrix.
```

Общие контракты:

- `oncraft-protocol` — serde DTO, JSON Lines framing, schema/ACK validation и единый 8 MiB message bound. Не содержит wgpu, winit или browser types.
- `oncraft-client-core` — snapshots/interpolation, cameras, frame preparation, assets, residency, animation, quality, technology manifests и benchmark reports. Не содержит GPU handles.
- `oncraft-wgpu-renderer` — единственный crate с обычной зависимостью `wgpu`; владеет device/queue, surfaces, pipelines, WGSL, GPU resources и passes.
- `oncraft-native` — TCP, winit window/input, native audio, CLI, backend selection и process lifecycle.
- `oncraft-web` — WebSocket, canvas, browser input/audio, WASM startup и WebGPU/WebGL2 selection.
- `render-client-rs/web-shell` — статический HTML/Vite launcher и Node runtime server; игрового или renderer-кода на TypeScript нет.
- `tools/render_scenes/*.json`, `tools/render_assets/*` — общие deterministic stress inputs и offline asset build для reference и Rust-клиентов.
- `docs/render-backends.md`, `docs/render-technologies.md`, `docs/render-content.md` — только фактически реализованные capabilities, fallback-и, команды и ограничения.

## 2. Capability matrix единого клиента

| Возможность | Native DX12 | Native Vulkan | Native OpenGL | WASM WebGPU | WASM WebGL2 |
|---|---|---|---|---|---|
| Выбор | runtime `--backend dx12` | runtime `--backend vulkan` | runtime `--backend gl` | startup `?gpu=webgpu` | startup `?gpu=webgl2` |
| Статус в wgpu | first class | first class | downlevel/best effort | browser target | reduced fallback |
| CPU frustum/distance culling | required | required | required | required | required |
| Instancing | required | required | required | required | required |
| Общий WGSL corpus | required | required | supported subset | required | supported subset |
| GPU timestamps | capability | capability | capability/downlevel | optional feature | unavailable в общем path |
| Compute culling | optional | optional | downlevel optional/off | optional | unavailable → CPU |
| Indirect drawing | optional | optional | downlevel optional/off | optional | unavailable → instanced |
| Mesh shaders | не baseline | не baseline | не baseline | не baseline | unavailable |
| PBR/CSM/HDR/post | общий path | общий path | reduced по capability | общий path | reduced по capability |
| Temporal inputs | по manifest | по manifest | limited fallback | по manifest | limited fallback |
| Vendor SDK/RT | isolated optional extension | isolated optional extension | unavailable в baseline | browser custom passes only | unavailable |
| Texture/low sky | required | required | required | required | required |

Любая optional возможность имеет runtime capability check, отдельный A/B switch и прежний fallback. Metal добавляется в документацию только после реального запуска на Apple hardware; наличие backend-а в `wgpu` не засчитывается как проверка OnCraft.

## 3. Единый критерий оптимизации

1. Зафиксировать baseline и raw report до изменения.
2. Доказать bottleneck: CPU preparation, submission, GPU execution, transport, memory или present.
3. Добавить один candidate за feature flag, сохранив baseline path.
4. Выполнить четыре 60-секундные пары после 10-секундного warm-up: B→C, C→B, B→C, C→B.
5. Сравнить rendered/presented FPS, frame p50/p95/p99, 1% low, GPU p95, draw calls, submitted/visible instances, память и input latency.
6. Candidate становится default только при пройденной визуальной/функциональной приёмке, p95 не хуже более чем на 5% и улучшении целевой метрики выше наблюдаемого разброса. Противоречивый результат получает `inconclusive`.
7. Parity с reference означает одинаковые commands/ACK и видимые IDs, сопоставимую композицию и отсутствие регрессий; pixel identity между разными GPU API не требуется.
8. Rust candidate не заменяет reference default, если он быстрее только на synthetic empty scene, но не проходит живой игровой цикл.
9. Для soak критерием является отсутствие роста памяти, очередей и ухудшения p95 после стабилизации.

## 4. File structure и границы crate-ов

Имя workspace-каталога — `render-client-rs`, а не `render-client`: путь `render-client/`
уже занят Kotlin-модулем `:render-snapshot-client` (разбор снапшотов на клиенте).
Два дерева с одним именем нельзя держать рядом: Gradle подхватывает каталоги
при сканировании, а `cargo` — по `Cargo.toml`, и первый же `git clean` или
`cargo build` в чужом каталоге путает результат.

```text
render-client-rs/
  Cargo.toml                    # workspace и общие pinned dependencies
  Cargo.lock                    # воспроизводимое dependency resolution
  rust-toolchain.toml           # stable + wasm32-unknown-unknown
  fixtures/                     # versioned protocol/snapshot/camera fixtures
  config/                       # backend, quality и technology selections
  tests/                        # Python live/capture/compare/soak harness
  crates/
    protocol/                   # DTO, serde, JSON Lines, schema/ACK validation
    client-core/                # pure Rust state, frame prep, assets, metrics
    wgpu-renderer/              # единственный обычный wgpu/WGSL renderer
    native/                     # winit + TCP + native audio + CLI executable
    web/                        # WASM/WebSocket/canvas/browser adapters
  web-shell/                    # Vite/HTML launcher и существующий Node relay
```

Правила зависимостей:

```text
protocol ◄── client-core ◄── wgpu-renderer ◄── native
      ▲            ▲               ▲
      └────────────┴───────────────┴──────── web
```

- `client-core` не импортирует `wgpu`; `protocol` не импортирует `client-core`.
- Native и web не содержат собственных material, culling, LOD, sky, PBR или post implementations.
- Не создаётся универсальный `IRenderer` с сотней методов. Общие данные — небольшие value types; GPU API находится только внутри `wgpu-renderer`.
- Optional vendor native extension получает собственный crate только в задаче, которая действительно его интегрирует. Пустой extension crate заранее не создаётся.
- `cargo tree --workspace --duplicates` не должен показывать две несовместимые версии `wgpu` из text/upscaler dependencies. Такая dependency блокируется до разрешения.

## 5. Нейтральные контракты современного renderer foundation

### 5.1. Кадр, геометрия и материалы

```rust
pub enum Visibility { Visible, FrustumCulled, DistanceCulled, Occluded }
pub enum LodLevel { Full, Sprite, Impostor }
pub enum MaterialModel { Unlit, MetallicRoughness, Custom }
pub enum AlphaMode { Opaque, Mask, Blend, Additive }

pub struct RenderItem {
    pub id: String,
    pub world: glam::Mat4,
    pub previous_world: glam::Mat4,
    pub bounding_radius: f32,
    pub mesh_id: u32,
    pub material_id: u32,
    pub render_layer_mask: u32,
    pub lod: LodLevel,
}

pub struct PreparedFrame {
    pub visible_items: Vec<u32>,
    pub submitted_instances: u32,
    pub culled_instances: u32,
}

pub enum CullingMode { Cpu, Compute }
pub enum SubmissionMode { Instanced, Indirect }

pub struct CameraView {
    pub view_projection: glam::Mat4,
    pub position: glam::Vec3,
    pub near: f32,
    pub far: f32,
}

pub struct FrameInput {
    pub items: Vec<RenderItem>,
    pub max_distance: f32,
}

pub struct ViewDescription {
    pub current: CameraView,
    pub previous: CameraView,
    pub render_size: [u32; 2],
    pub display_size: [u32; 2],
    pub frame_index: u64,
    pub history_reset: bool,
}

pub struct FrameTimings {
    pub cpu_submit_ms: f64,
    pub gpu_pass_ms: std::collections::BTreeMap<String, f64>,
}

pub struct MaterialDescription {
    pub model: MaterialModel,
    pub alpha_mode: AlphaMode,
    pub double_sided: bool,
    pub base_color_texture: Option<String>,
    pub metallic_roughness_texture: Option<String>,
    pub normal_texture: Option<String>,
    pub occlusion_texture: Option<String>,
    pub emissive_texture: Option<String>,
    pub base_color_factor: [f32; 4],
    pub metallic_factor: f32,
    pub roughness_factor: f32,
    pub alpha_cutoff: f32,
    pub emissive_factor: [f32; 3],
    pub required_extensions: Vec<String>,
    pub used_extensions: Vec<String>,
}
```

`prepare_frame(&FrameInput, &CameraView) -> PreparedFrame` детерминированно выполняет CPU frustum/distance culling, LOD selection и stable mesh/material ordering; прозрачные элементы остаются отдельной упорядоченной группой.

- Vertex layouts описывают positions, indices, normals, tangents/handedness, UV0/UV1, optional color, joints/weights, morph deltas, material/primitive ID, bounds, LOD и optional meshlets. Не создаётся один раздутый vertex struct для всех режимов.
- Основные shader stages — vertex/fragment/compute. Mesh/amplification и ray stages не входят в общий baseline.
- Compute workgroups/shared memory, atomics, barriers, subgroup operations и indirect dispatch включаются только по `wgpu::Features`/downlevel capabilities. Нельзя предполагать конкретный subgroup size.
- PBR baseline — metallic-roughness, base color, normal, ORM, emissive, opaque/mask/blend, double-sided, tangent-space normals, mipmaps и anisotropy по capability.
- Clearcoat, sheen, anisotropy, transmission, iridescence и subsurface — именованные extensions. Unsupported required extension отклоняет asset; unsupported optional extension получает documented core fallback без исчезновения объекта.
- `ShaderPermutationKey { pass, material_model, layout_hash, alpha_mode, features, quality_tier }` допускает только явно перечисленные variants. Source hash, shader cache и pipeline cache разделены.
- WGSL является основным authoring format. Не добавляется второй обязательный shader language или Slang toolchain.
- Opaque, mask, transparent/additive, sky, decals, particles, water, UI и debug имеют отдельные layers/passes. Сортированная прозрачность — baseline; OIT требует отдельного gate.

### 5.2. Именованные ресурсы и technology adapters

| Имя | Назначение |
|---|---|
| `sceneColor` | Линейный HDR/LDR цвет до UI и post |
| `sceneDepth` | Opaque depth с явными transparent rules |
| `motionVectors` | Current→previous screen motion, включая animation |
| `normalRoughness` | Optional lighting/effect input |
| `materialData` | Optional material/object ID |
| `shadowAtlas` | CSM/local shadow tiles и metadata |
| `ambientOcclusion` | Optional AO |
| `reflections` | Optional SSR/RT/probe result |
| `volumetrics` | Optional froxel/raymarched result |
| `reactiveMask` | Particles/transparency/emissive temporal mask |
| `historyColor` | Temporal history с явным lifetime |
| `bloom` | Bounded HDR bloom chain |
| `outputColor` | Display-referred scene до UI |
| `uiColor` | UI после scene post/upscale |
| `debugColor` | Отдельный diagnostics output |

```rust
pub enum PassStage {
    PreFrame, ResourceUpload, Culling, Shadows, DepthPrepass,
    Geometry, Lighting, Decals, Transparent, Volumetrics,
    RayTracing, PostProcess, Upscale, Ui, Present,
}

pub struct TechnologyManifest {
    pub id: String,
    pub version: String,
    pub stage: PassStage,
    pub inputs: Vec<String>,
    pub outputs: Vec<String>,
    pub required_capabilities: Vec<String>,
    pub optional_capabilities: Vec<String>,
    pub fallback_id: Option<String>,
    pub license_record: String,
}

pub struct FrameMetadata {
    pub view: ViewDescription,
    pub jitter: [f32; 2],
    pub unjittered_projection: glam::Mat4,
    pub delta_seconds: f32,
    pub camera_cut: bool,
    pub resize_generation: u64,
    pub render_layer_mask: u32,
    pub quality_generation: u64,
}

pub struct TechnologyContext<'a> {
    pub frame: &'a FrameMetadata,
    pub capabilities: &'a BackendCapabilities,
    pub resources: &'a mut FrameResourceMap,
}

pub enum TechnologyError {
    Unsupported(String),
    InvalidInputs(String),
    Execution(String),
}

pub trait TechnologyAdapter {
    fn initialize(&mut self, context: &TechnologyContext) -> Result<(), TechnologyError>;
    fn execute(&mut self, context: &mut TechnologyContext) -> Result<(), TechnologyError>;
    fn resize(&mut self, context: &mut TechnologyContext) -> Result<(), TechnologyError>;
    fn reset_history(&mut self);
    fn shutdown(&mut self);
}
```

`TechnologyManifest` находится в `client-core`; `TechnologyAdapter`, `TechnologyContext` и `FrameResourceMap` — в `wgpu-renderer`. Map связывает стабильные имена с фактическими texture/buffer views, а в `client-core` попадают только descriptors. `FrameMetadata` дополнительно хранит current/previous camera data через `ViewDescription`. Registry выбирает строго `manifest.id + actual backend + adapter features + SDK version`; отсутствие требований выбирает fallback или baseline.

### 5.3. Освещение, анимация и поверхностные режимы

Базовый frame:

```text
ResourceUpload → Culling → Shadows → optional DepthPrepass
→ Opaque/Sky → Lighting/IBL → Decals → Transparent/Water/VFX
→ Volumetrics → optional SSR/RT composite → HDR Post
→ Upscale → ToneMap/OutputTransform → UI → Present
```

| Система | Первый общий vertical slice | Fallback/граница |
|---|---|---|
| Источники света | directional/point/spot, IBL | many-light/clustered только после профиля |
| Тени | CSM, local atlas, PCF, bias/normal bias | fewer cascades/unshadowed local lights |
| GI/reflections | probes, environment, baked inputs | SSAO/SSR/DDGI/RTGI отдельно |
| HDR/post | exposure, bloom, tone map, LUT, dithering | каждый optional pass отключается |
| Skeletal/morph | CPU sampling/blending, GPU palettes, previous pose | bind pose с диагностикой |
| Particles/decals | bounded CPU pools, billboards/flipbooks/projectors | drop low-priority visual work |
| Terrain | heightfield tiles, LOD hysteresis, splat maps | simpler LOD, collision остаётся отдельно |
| Water | waves, Fresnel, depth fade/foam, probe reflections | без обязательного SSR/FFT |
| Vegetation | instancing, wind, LOD/impostors | density tiers и bounded overdraw |
| Destruction | authored intact/fractured variants | без runtime CSG и renderer physics |
| Cameras | current/previous matrices, layers, resize | split screen только по требованию режима |

### 5.4. RT-ready descriptions без production-зависимости от experimental API

- `RayGeometryDescription` содержит geometry ID, formats/strides, triangle/AABB inputs, materials, opacity, transform и rebuild/refit policy.
- `RayInstanceDescription` содержит stable instance ID, geometry reference, current/previous transform, visibility mask и material mapping.
- `prepare_ray_scene(current, previous, residency)` возвращает ordered build/refit/remove operations и отклоняет stale/unloaded geometry. Тип не содержит `wgpu::Blas`, `wgpu::Tlas` или native handles.
- Skinned/morphed/fractured meshes не притворяются статичными. Streaming eviction и floating-origin rebase обновляют operations согласованно с raster scene.
- BLAS/TLAS/scratch и shader tables принадлежат конкретному experimental/vendor adapter-у. Общий renderer не создаёт их в baseline.
- В `wgpu` разрешается только отдельный `experimental-rt` spike с явным предупреждением о breaking changes. Он не засчитывается как production RTGI/RTX support.
- Всегда доступны probes/cubemaps и raster shadows/AO. SSR обязан смешиваться с probes на misses и screen edges.

### 5.5. Streaming и память

`WorldCellKey { world_id, lod, x, y, z }` адресует immutable render-cell snapshot. `AssetRequest { id, content_hash, priority, generation, budget_class }` проходит `Requested → Loading → Ready → Uploading → Resident → Evicted`.

- I/O и decompression выполняются вне render thread; `wgpu::Queue` uploads принадлежит render owner.
- Очереди I/O/decode/upload/eviction ограничены; повторный запрос дедуплицируется по `id + content_hash`.
- Late response со старой generation безопасно отбрасывается; optional visual placeholder не заменяет gameplay collision/targeting.
- RAM/VRAM/texture/mesh budgets и upload bytes per frame фиксируются в resolved quality.
- Stress route включает cell boundaries, teleport, resize, reconnect и floating-origin rebase.
- Обычный bounded file I/O — обязательный fallback. DirectStorage не является частью единого baseline.

### 5.6. Quality и границы первой версии

`QualityProfile` хранит requested values, а `ResolvedQualityProfile` — фактические shadow/light/GI/volumetric/particle/vegetation/water/LOD/texture/render-scale values после capability resolution. `Low` сохраняет корректные color spaces, PBR/unlit, силуэты и UI. SDR — baseline; display HDR требует отдельного surface/color-space gate.

Первый surface mode включает один PBR asset, directional light + IBL, CSM, HDR/bloom/tone map, одну skinned+morph модель, небольшой terrain/water/vegetation срез и bounded streaming route. RTGI, SSR, froxels, GPU particles и runtime destruction остаются независимыми кандидатами.

### 5.7. Первичные технические ориентиры

- [wgpu repository и platform support](https://github.com/gfx-rs/wgpu) — актуальные native/WASM backend-ы, environment selection и статус GL.
- [wgpu web platform guide](https://wgpu.rs/doc/wgpu/documentation/platforms/web/index.html) — WebGPU/WebGL2 WASM builds и ограничения fallback.
- [wgpu experimental ray tracing](https://wgpu.rs/doc/src/wgpu/documentation/extensions/ray_tracing.rs.html) — ray query scope и нестабильность API.
- [W3C WebGPU](https://www.w3.org/TR/webgpu/) — features/limits, resource binding и portability boundaries.
- [Khronos glTF 2.0](https://registry.khronos.org/glTF/specs/2.0/glTF-2.0.html) — PBR, texture color spaces, skins, morphs и animation.
- [Vulkan Ray Tracing Guide](https://docs.vulkan.org/guide/latest/extensions/ray_tracing.html) — требования только для будущего isolated native extension.
- [PIX DirectX Raytracing](https://learn.microsoft.com/en-us/windows/pix/gpu-captures/directx-raytracing) — DXR tiers и acceleration structures только для vendor/native spike.

---

### Task 1: Зафиксировать merged-main baseline и закрыть correctness-дефекты

**Files:**
- Modify: `render-dx12/tests/live_interactions.py`
- Create: `render-dx12/tests/capture_empty_activities.py`
- Modify only after reproduction: `render-dx12/src/presentation/InteractionPresentation.cpp`, `LocationPresentation.cpp`
- Modify: `render-dx12/tests/presentation_tests.cpp`
- Modify: `docs/render-acceptance.md`
- Create: `docs/render-backends.md`

**Interfaces:**
- Preserve `GameInput.completeLanding(const Snapshot&)` and automatic `COMPLETE_LANDING` dispatch from `render-dx12/src/main.cpp`.
- New capture uses real `activities=[]`, returns non-black frame statistics and writes `render-dx12/build/empty-activities.png` plus `.txt`.
- Baseline records backend, commit, dimensions, VSync, scene, object counts and stop reason; missing metrics are `n/a`.

- [ ] **Step 1: Reproduce both defects before production changes**

```bash
python render-dx12/tests/live_interactions.py
python render-dx12/tests/capture_empty_activities.py
```

Expected initially: stale landing-ACK wait and a failing/missing empty-state capture. Save logs under `render-dx12/build/`.

- [ ] **Step 2: Add a failing empty-activities presentation test**

Use open activities view, `activities=[]`, no dialogue choices and valid navigation. Assert visible empty-state title/body and no action button for nonexistent Activity.

```bash
"C:\Program Files\CMake\bin\ctest.exe" --test-dir render-dx12/build -C Debug -R presentation --output-on-failure
```

Require the new case to fail before correcting production code.

- [ ] **Step 3: Correct only the stale script and empty state**

Wait for client-generated `COMPLETE_LANDING` ACK and subsequent `PLANET` snapshot. Render an explicit empty state without demo substitution. Do not change submission, shaders or performance flags.

- [ ] **Step 4: Verify the functional reference**

```bash
"C:\Program Files\CMake\bin\cmake.exe" --build render-dx12/build --config Debug
"C:\Program Files\CMake\bin\ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure
python render-dx12/tests/live_interactions.py
python render-dx12/tests/capture_empty_activities.py
python render-dx12/tests/capture_interactions.py
```

Expected: all discovered CTest tests pass; SPACE→PLANET→FACILITY→SPACE passes; inspected empty state is readable.

- [ ] **Step 5: Record the reference architecture and commit**

`docs/render-backends.md` marks Rust/wgpu as planned, DX12/OpenGL as current references and DX11 as outside the main line. Record only fresh results.

```bash
git add render-dx12/tests/live_interactions.py render-dx12/tests/capture_empty_activities.py render-dx12/tests/presentation_tests.cpp render-dx12/src/presentation/InteractionPresentation.cpp render-dx12/src/presentation/LocationPresentation.cpp docs/render-acceptance.md docs/render-backends.md
git diff --cached --check
git commit -m "test(render): stabilize merged DX12 acceptance baseline"
```

### Task 2: Ввести общий benchmark schema и deterministic stress-сцены

**Files:**
- Create: `render-config/benchmark-report-v1.json`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/FrameBenchmark.kt`
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/FrameBenchmarkTest.kt`
- Create: `render-dx12/src/diagnostics/BenchmarkReport.h`, `BenchmarkReport.cpp`
- Create: `render-dx12/tests/benchmark_report_tests.cpp`
- Modify: `render-dx12/src/main.cpp`, `render-dx12/CMakeLists.txt`, `render-dx12/tests/performance_compare.py`
- Create: `tools/render_scenes/typical-30.json`, `mixed-1000.json`, `dense-10000.json`, `planet-100k.json`, `dense-sky.json`
- Create: `tools/render_benchmark.py`, `tools/test_render_benchmark.py`

**Interfaces:**

```text
renderBenchmarkVersion = 1
client = reference-lwjgl | reference-dx12 | rust-wgpu-native | rust-wgpu-web
backend = opengl33 | opengl4 | dx12 | vulkan | webgpu | webgl2
scene, seed, commit, os, gpu, deviceUuid, driver, runtime
assetManifestHash, resolvedQualityProfile, resolvedQualityHash
clientWidth, clientHeight, renderWidth, renderHeight, displayWidth, displayHeight
vsync, presentMode, frameLimit, warmupMs, durationMs, frames, stopReason
renderedAverageFps, presentedAverageFps
frameP50Ms, frameP95Ms, frameP99Ms, onePercentLowFps, inputLatencyMs
gpuSamples, gpuP50Ms, gpuP95Ms, passGpuMs{}
drawCalls, submittedInstances, visibleInstances, culledInstances, meshletsSubmitted
snapshotBytesMax, ramBytesMax, vramBytesMax
residentCells, streamingQueueMax, uploadBytesMax, staleAssetsRejected, evictedBytes
technologies[] = { id, version, backendAdapter, resolvedCapabilities, fallbackUsed }
sdkVersions[], coldCache, firstUseHitchMs, limitations[]
```

Unavailable numeric values are `null` with `limitations`, never fabricated zero. Comparator rejects mismatched scene, seed, asset manifest, quality, resolution, backend, present mode and technology manifest unless explicit diagnostic `--allow-metadata-mismatch` is used.

- [ ] **Step 1: Write failing schema, percentile and scene tests**

Cover p50/p99, metadata round-trip, null GPU values, bounded samples, different seeds and required `DURATION`. Validate positive object counts, finite cameras, fixed routes and unique IDs.

- [ ] **Step 2: Confirm RED**

```bash
JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot" ./gradlew.bat :render-lwjgl:test --tests org.oncraft.render.lwjgl.FrameBenchmarkTest --console=plain
python -m unittest tools.test_render_benchmark -v
```

Expected: missing schema fields, scene files and comparator produce failures.

- [ ] **Step 3: Implement reference reports without rendering changes**

Keep existing text keys consumed by `render_report.py`; add JSON companion. DX12 records actual main-loop frame intervals separately from CPU `Renderer::render` duration. Add common benchmark flags while preserving `--frames N` smoke.

- [ ] **Step 4: Build deterministic stress inputs**

`typical-30` follows normal density; `mixed-1000` controls FULL/SPRITE/DOT proportions; `dense-10000` places objects inside the frustum with overlap; `planet-100k` adds roughly 100k triangles and near debris; `dense-sky` fixes worst intended sky overdraw. Snapshot-only scenes set `domainAiSimulated=false`.

- [ ] **Step 5: Verify equivalent reports and commit**

```bash
JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot" ./gradlew.bat :render-lwjgl:check --console=plain
"C:\Program Files\CMake\bin\cmake.exe" --build render-dx12/build --config Debug
"C:\Program Files\CMake\bin\ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure
python -m unittest tools.test_render_benchmark -v
python render-dx12/tests/render_smoke.py
```

Run one 60-second OpenGL and DX12 `typical-30`; confirm identical metadata and real DX12 intervals. Stop created processes.

```bash
git add render-config/benchmark-report-v1.json render-lwjgl render-dx12/src/diagnostics render-dx12/tests/benchmark_report_tests.cpp render-dx12/src/main.cpp render-dx12/CMakeLists.txt render-dx12/tests/performance_compare.py tools/render_scenes tools/render_benchmark.py tools/test_render_benchmark.py
git diff --cached --check
git commit -m "test(render): add cross-client benchmark contract"
```

### Task 3: Создать Rust workspace и protocol compatibility layer

**Files:**
- Create: `docs/superpowers/specs/2026-11-10-rust-wgpu-client-design.md`
- Create: `render-client-rs/Cargo.toml`, `Cargo.lock`, `rust-toolchain.toml`
- Create: `render-client-rs/crates/protocol/Cargo.toml`
- Create: `render-client-rs/crates/protocol/src/lib.rs`, `messages.rs`, `json_lines.rs`, `error.rs`
- Create: `render-client-rs/crates/protocol/tests/schema_v1.rs`, `json_lines.rs`
- Create: `render-client-rs/fixtures/snapshot-v1.json`, `command-v1.json`, `command-ack-v1.json`, `protocol-error-v1.json`
- Modify: `.gitignore`, `docs/render-backends.md`, `docs/INDEX.md`

**Interfaces:**

```rust
pub const RENDER_SCHEMA_VERSION: u32 = 1;
pub const MAX_RENDER_MESSAGE_BYTES: usize = 8 * 1024 * 1024;

pub enum RenderServerMessage {
    Snapshot(RenderSnapshot),
    CommandAck(CommandAck),
    ProtocolError(RenderProtocolError),
}

pub fn decode_server_line(line: &str) -> Result<RenderServerMessage, ProtocolError>;
pub fn encode_command_line(command: &RenderCommand) -> Result<String, ProtocolError>;

pub struct JsonLinesDecoder { /* bounded partial UTF-8 buffer */ }
impl JsonLinesDecoder {
    pub fn push(&mut self, bytes: &[u8]) -> Result<Vec<RenderServerMessage>, ProtocolError>;
}
```

Serde field names and defaults mirror `RenderContract.kt`. `sequence` is monotonic within a connection; a reconnect resets ordering through an explicit connection generation rather than accepting stale snapshots.

- [ ] **Step 1: Write the design and failing schema tests**

The design records the five-crate dependency rule, two packages, native backend selection, browser fallback and retirement gates. Fixtures are serialized examples of actual schema v1, not newly invented protocol fields. Tests cover every enum used by current SPACE/PLANET/FACILITY/combat flows, defaults, unknown additive fields, malformed JSON and wrong schema.

- [ ] **Step 2: Confirm RED and scaffold only protocol**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml -p oncraft-protocol
```

Expected first: manifest/target does not exist. Then create workspace and protocol types; keep wgpu/native/web dependencies out of this task.

- [ ] **Step 3: Implement bounded incremental JSON Lines decoding**

Test split UTF-8 codepoints, multiple messages per read, empty lines, exactly 8 MiB and over-limit messages. Over-limit input returns `MessageTooLarge` and clears connection usability; it does not allocate indefinitely or forward a partial snapshot.

- [ ] **Step 4: Verify command/ACK semantics**

Round-trip command IDs and all current `RenderCommandKind` values. Tests reject duplicate pending IDs at the client-core boundary in Task 4; protocol itself remains serialization/framing only.

- [ ] **Step 5: Verify and commit**

```bash
cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check
cargo test --manifest-path render-client-rs/Cargo.toml -p oncraft-protocol
cargo clippy --manifest-path render-client-rs/Cargo.toml -p oncraft-protocol --all-targets -- -D warnings
```

Add `render-client-rs/target/`, `render-client-rs/pkg*/`, `render-client-rs/web-shell/dist/`, `node_modules/` and test output to `.gitignore`; commit `Cargo.lock` for reproducibility.

```bash
git add docs/superpowers/specs/2026-11-10-rust-wgpu-client-design.md render-client-rs .gitignore docs/render-backends.md docs/INDEX.md
git diff --cached --check
git commit -m "feat(render): add Rust protocol compatibility foundation"
```

### Task 4: Реализовать client-core и native TCP/snapshot parity

**Files:**
- Create: `render-client-rs/crates/client-core/Cargo.toml`
- Create: `render-client-rs/crates/client-core/src/lib.rs`, `runtime.rs`, `interpolation.rs`, `camera.rs`, `frame.rs`, `capabilities.rs`, `benchmark.rs`
- Create: `render-client-rs/crates/client-core/tests/frame_preparation.rs`, `runtime.rs`, `benchmark.rs`
- Create: `render-client-rs/crates/native/Cargo.toml`
- Create: `render-client-rs/crates/native/src/main.rs`, `bridge.rs`, `cli.rs`
- Create: `render-client-rs/tests/protocol_parity.py`
- Modify: `render-client-rs/Cargo.toml`, `Cargo.lock`

**Interfaces:**

```rust
pub struct BackendCapabilities {
    pub instancing: bool,
    pub compute_culling: bool,
    pub indirect_drawing: bool,
    pub gpu_timestamps: bool,
    pub occlusion: bool,
    pub features: std::collections::BTreeMap<String, bool>,
}

pub fn prepare_frame(input: &FrameInput, camera: &CameraView) -> PreparedFrame;
pub fn interpolate_snapshots(previous: &SnapshotState, current: &SnapshotState, alpha: f32) -> VisualState;
```

Native CLI starts with `--port`, `--host`, `--snapshot FILE`, `--dump-snapshot FILE`, `--connect-seconds N` and `--frames N`. It can validate a real bridge and print sequence/location/object counts without creating a GPU device.

- [ ] **Step 1: Add failing frame preparation and interpolation tests**

Cover each frustum plane, behind-camera and far rejection, stable ordering, transparent order, shuffled input and `submitted + culled == input`. Interpolation tests cover heading wrap, player/ship identity, location transitions, missing previous entity and alpha clamping.

- [ ] **Step 2: Implement pure client-core**

Use bounded reusable output vectors, stable mesh/material sorting and no GPU types. Visual interpolation never changes authoritative IDs, command state or gameplay positions in incoming snapshots.

- [ ] **Step 3: Implement native TCP runtime and pending ACK tracking**

Reader thread owns socket reads; latest snapshot is swapped under a short lock; commands use unique IDs and bounded pending ACK capacity. Disconnect/reconnect increments connection generation and rejects older snapshots. Shutdown closes the socket before joining the reader.

- [ ] **Step 4: Prove protocol parity against both reference paths**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml -p oncraft-client-core -p oncraft-native
python render-client-rs/tests/protocol_parity.py --reference dx12
python render-client-rs/tests/protocol_parity.py --reference opengl
```

Send the same command fixtures, compare ACK results and decoded snapshot fields, then dump one real snapshot from each shared bridge run. No renderer is added yet.

- [ ] **Step 5: Verify and commit**

```bash
cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check
cargo clippy --manifest-path render-client-rs/Cargo.toml --workspace --all-targets -- -D warnings
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python -m unittest tools.test_render_benchmark -v
```

```bash
git add render-client-rs
git diff --cached --check
git commit -m "feat(render): add shared Rust client core and TCP runtime"
```

### Task 5: Создать единый wgpu native vertical slice

**Files:**
- Create: `render-client-rs/crates/wgpu-renderer/Cargo.toml`
- Create: `render-client-rs/crates/wgpu-renderer/src/lib.rs`, `renderer.rs`, `device.rs`, `surface.rs`, `resources.rs`, `instance_batch.rs`, `scene.rs`, `sky.rs`, `error.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/scene.wgsl`, `sky.wgsl`
- Create: `render-client-rs/crates/wgpu-renderer/tests/capabilities.rs`, `resource_lifecycle.rs`
- Create: `render-client-rs/crates/native/src/window.rs`, `render_loop.rs`
- Create: `render-client-rs/tests/capture_native.py`, `compare_reference.py`
- Modify: `render-client-rs/crates/native/src/main.rs`, `cli.rs`
- Modify: `render-client-rs/Cargo.toml`, `Cargo.lock`

**Interfaces:**

```rust
pub enum NativeBackend { Auto, Dx12, Vulkan, Gl }

pub struct RendererOptions {
    pub requested_backend: NativeBackend,
    pub power_preference: wgpu::PowerPreference,
    pub culling: CullingMode,
    pub submission: SubmissionMode,
    pub frames_in_flight: u32,
}

impl WgpuRenderer {
    pub fn resize(&mut self, width: u32, height: u32) -> Result<(), RenderError>;
    pub fn render(&mut self, frame: &PreparedFrame, view: &ViewDescription) -> Result<FrameTimings, RenderError>;
    pub fn reset_history(&mut self);
    pub fn shutdown(&mut self);
}
```

CLI adds `--backend auto|dx12|vulkan|gl`, `--demo`, `--scene PATH`, `--hidden`, `--no-audio`, `--benchmark-seconds`, `--warmup-seconds`, `--benchmark-report PATH`. Defaults are CPU culling, instanced drawing, classic geometry and two frames in flight.

- [ ] **Step 1: Add failing capability and lifecycle tests**

Fake adapter metadata verifies feature detection, unsupported limits and fallback diagnostics. Resource tests cover zero-size resize, bounded frames in flight, device-lost error propagation, history reset and idempotent shutdown. No feature is requested speculatively.

- [ ] **Step 2: Implement device/surface ownership and error scopes**

Native shell owns winit window/event loop; renderer owns instance/device/queue/surface and all GPU resources. Record actual backend, adapter name/type, vendor/device IDs, features and limits in benchmark metadata. Use validation/error scopes in development.

- [ ] **Step 3: Implement the shared WGSL scene and sky**

Render indexed meshes, CPU-prepared instanced ships/bodies, depth, camera, current layered procedural sky and low texture sky. Preserve sky seam correction and independent layer motion without creating one draw call per nebula layer.

- [ ] **Step 4: Connect real snapshots and deterministic captures**

Run `typical-30` from file and live bridge, render 120 smoke frames, resize and reconnect. Capture the same camera with reference DX12/OpenGL and Rust; compare composition, depth, visible IDs and instance counts, not pixel identity.

- [ ] **Step 5: Verify DX12 first, then smoke Vulkan and GL**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
cargo run --manifest-path render-client-rs/Cargo.toml -p oncraft-native -- --backend dx12 --scene tools/render_scenes/typical-30.json --frames 120
python render-client-rs/tests/capture_native.py --backend dx12 --scene typical-30
python render-client-rs/tests/capture_native.py --backend vulkan --scene typical-30
python render-client-rs/tests/capture_native.py --backend gl --scene typical-30
```

A downlevel GL limitation receives an explicit fallback row; it is not hidden by forcing DX12. Stop all created processes after captures.

- [ ] **Step 6: Commit the vertical slice**

```bash
git add render-client-rs
git diff --cached --check
git commit -m "feat(render): add unified wgpu native scene client"
```

### Task 6: Достичь native functional и visual parity

**Files:**
- Create: `render-client-rs/crates/client-core/src/input.rs`, `commands.rs`, `presentation.rs`, `audio.rs`
- Create: `render-client-rs/crates/client-core/tests/commands.rs`, `presentation.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/overlay.rs`, `text.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/overlay.wgsl`
- Create: `render-client-rs/crates/native/src/input.rs`, `audio.rs`
- Create: `render-client-rs/tests/live_commands.py`, `live_interactions.py`, `capture_locations.py`, `capture_combat.py`
- Modify: `render-client-rs/crates/native/src/render_loop.rs`, `window.rs`
- Modify: `docs/render-acceptance.md`

**Interfaces:**
- `CommandRuntime` is the only source of outgoing commands; pending IDs are bounded and ACKs update UI feedback without replaying commands.
- `PresentationModel` derives SPACE/PLANET/FACILITY, dialogue, activities, market and empty states from snapshots without game rules.
- `AudioEngine` is a visual-client boundary with `NullAudioEngine` fallback; native audio has no access to domain state.
- Existing automatic landing behavior and all current `RenderCommandKind` values match the reference.

- [ ] **Step 1: Add failing command and presentation tests**

Cover duplicate command prevention, ACK timeout, reconnect, autopilot/combat/landing/facility/dialogue/activity/market commands, empty activities and terminal dialogue. Verify no nonexistent choice or Activity action is emitted.

- [ ] **Step 2: Implement native input and presentation**

Port interaction behavior from the reference, not its C++/Kotlin implementation wholesale. Keep the B8 UI reference unchanged; renderer overlays reproduce current interaction layout and Russian text without inventing live values.

- [ ] **Step 3: Implement text/overlay composition and audio fallback**

Use a text dependency compatible with the exact pinned wgpu version and verify `cargo tree --workspace --duplicates`. UI is composed after scene post. Native audio loads local approved formats; unavailable device selects `NullAudioEngine` with diagnostics.

- [ ] **Step 4: Run the complete live interaction gate**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/live_commands.py --backend dx12
python render-client-rs/tests/live_interactions.py --backend dx12
python render-client-rs/tests/capture_combat.py --backend dx12
python render-client-rs/tests/capture_locations.py --backend dx12
```

Require SPACE/combat/PLANET/FACILITY, empty/non-empty activities, dialogue choice, market, landing/takeoff, reconnect, resize, theme and both sky modes. Inspect Russian text and compare against reference captures.

- [ ] **Step 5: Run performance parity before changing defaults**

Run four A/B pairs on `typical-30`, `mixed-1000`, `dense-10000`, `planet-100k` and `dense-sky`: reference DX12 versus Rust DX12, then reference OpenGL versus Rust DX12 as a separate diagnostic. Do not treat different backends as an optimization proof.

- [ ] **Step 6: Commit only after the gate passes**

```bash
git add render-client-rs docs/render-acceptance.md
git diff --cached --check
git commit -m "feat(render): reach native wgpu interaction parity"
```

### Task 7: Подтвердить DX12/Vulkan/OpenGL matrix и выбрать native default

**Files:**
- Create: `render-client-rs/tests/backend_matrix.py`, `soak_native.py`
- Create: `render-client-rs/config/backends.json`
- Modify: `render-client-rs/crates/wgpu-renderer/src/device.rs`, `resources.rs`
- Modify: `render-client-rs/crates/native/src/cli.rs`
- Modify: `docs/render-backends.md`, `docs/render-acceptance.md`, `docs/PERFORMANCE.md`

**Interfaces:**
- `BackendSelection` records requested/actual backend and fallback reason; forcing an unavailable backend is an error, while `auto` may select a documented fallback.
- `ResolvedQualityProfile` prevents compute/temporal/high-resource features on unsupported GL paths.
- Default backend remains configurable until same-session reports and soak are complete.

- [ ] **Step 1: Add failing selection and quality-resolution tests**

Cover forced unavailable backend, software adapter rejection for benchmark, high-performance selection, missing timestamp/compute features, resize generations and quality fallback. Ensure `auto` never reports requested Vulkan as actual Vulkan when GL was selected.

- [ ] **Step 2: Run functional matrix on all three native backends**

For DX12, Vulkan and GL run live commands, interactions, combat, locations, resize, reconnect, theme and sky captures. Any reduced GL feature is recorded with its actual fallback; no backend-specific scene renderer is introduced.

- [ ] **Step 3: Run controlled performance comparisons**

Use identical snapshots, quality and resolutions for Rust DX12/Vulkan/GL. Compare against reference DX12/OpenGL only in matching-backend rows. Save raw reports and label software/integrated adapter runs invalid for performance acceptance.

- [ ] **Step 4: Run 30-minute native soak**

Cycle locations, reconnect, resize and camera routes. Require bounded RAM/VRAM estimates, no stale command growth, no accumulating p95 hitch and clean shutdown. Record driver and wgpu versions.

- [ ] **Step 5: Select the native default and define reference retirement gate**

Choose DX12 or Vulkan from evidence; keep explicit backend override. Existing C++ DX12/LWJGL remain available until WASM parity and final matrix also pass. Document the exact removal gate instead of deleting them now.

```bash
cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check
cargo clippy --manifest-path render-client-rs/Cargo.toml --workspace --all-targets -- -D warnings
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/backend_matrix.py --suite standard
python render-client-rs/tests/soak_native.py --minutes 30
```

- [ ] **Step 6: Commit observed support**

```bash
git add render-client-rs docs/render-backends.md docs/render-acceptance.md docs/PERFORMANCE.md
git diff --cached --check
git commit -m "test(render): verify unified native backend matrix"
```

### Task 8: Добавить WASM package с WebGPU и WebGL2 fallback

**Files:**
- Modify: `ui-web/server/runtime-server.mjs`, `ui-web/server/runtime-server.node-test.mjs`
- Create: `render-client-rs/crates/web/Cargo.toml`
- Create: `render-client-rs/crates/web/src/lib.rs`, `runtime.rs`, `canvas.rs`, `input.rs`, `audio.rs`, `error.rs`
- Create: `render-client-rs/web-shell/package.json`, `vite.config.ts`, `index.html`, `server.mjs`
- Create: `render-client-rs/web-shell/src/main.ts`, `style.css`
- Create: `render-client-rs/web-shell/tests/browser.spec.ts`, `transport.spec.ts`
- Modify: `render-client-rs/Cargo.toml`, `Cargo.lock`, `docs/render-backends.md`, `docs/INDEX.md`

**Interfaces:**
- Browser startup accepts `?gpu=auto|webgpu|webgl2`; auto tries WebGPU and explicitly falls back to WebGL2 with a visible diagnostic.
- Web shell imports `createRuntimeServer`; it does not implement a second TCP relay or TypeScript renderer.
- `createRuntimeServer` uses `maxRenderMessageBytes = 8 * 1024 * 1024` consistently for TCP buffering and WebSocket payload limits while preserving existing HUD behavior.
- `oncraft-web` reuses protocol, client-core and wgpu-renderer; WebGL2 resolves reduced capabilities and CPU culling.

- [ ] **Step 1: Add failing transport and browser fallback tests**

Node tests deliver fragmented multibyte UTF-8 messages below, at and above 8 MiB. Browser tests cover absent `navigator.gpu`, failed device request, forced WebGL2, device loss and visible fallback rather than black canvas.

- [ ] **Step 2: Correct the shared runtime adapter**

Parameterize byte bounds without changing schema v1 or status/error envelopes. Run existing `ui-web` server tests before connecting WASM.

- [ ] **Step 3: Build both WASM variants from the same crates**

```bash
rustup target add wasm32-unknown-unknown
wasm-pack build render-client-rs/crates/web --target web --out-dir ../../web-shell/public/pkg-webgpu --no-default-features --features webgpu
wasm-pack build render-client-rs/crates/web --target web --out-dir ../../web-shell/public/pkg-webgl --no-default-features --features webgl
```

Both packages use the same renderer sources and WGSL corpus. The launcher selects the package/instance path and never duplicates scene code.

- [ ] **Step 4: Reach browser functional and visual parity**

Connect WebSocket commands/ACK, snapshots, camera/input, locations, combat, dialogue/activities and overlays. Handle resize, reconnect, browser refresh, hidden-tab benchmark invalidation and device loss. UI remains after scene composition.

- [ ] **Step 5: Verify and commit**

```bash
npm --prefix ui-web run test:server
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
npm --prefix render-client-rs/web-shell run build
npm --prefix render-client-rs/web-shell test
npm --prefix render-client-rs/web-shell run test:e2e
```

Inspect Chrome/Edge WebGPU and WebGL2 captures at 1920×1080 and narrow viewport. Export benchmark JSON with actual `requestAnimationFrame` intervals and unavailable GPU metrics as `null`. Stop Node/browser/bridge processes.

```bash
git add ui-web/server/runtime-server.mjs ui-web/server/runtime-server.node-test.mjs render-client-rs docs/render-backends.md docs/INDEX.md
git diff --cached --check
git commit -m "feat(render): add shared Rust WASM WebGPU and WebGL2 client"
```

### Task 9: Добавить measured GPU telemetry, compute culling и indirect submission

**Files:**
- Create: `render-client-rs/crates/wgpu-renderer/src/gpu_timer.rs`, `compute_culling.rs`, `indirect.rs`, `pipeline_cache.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/culling.wgsl`
- Create: `render-client-rs/crates/wgpu-renderer/tests/gpu_pipeline.rs`, `culling_equivalence.rs`
- Create: `render-client-rs/tests/gpu_ab.py`
- Modify: `render-client-rs/crates/wgpu-renderer/src/renderer.rs`, `device.rs`
- Modify: `render-client-rs/crates/native/src/cli.rs`, `render-client-rs/crates/web/src/lib.rs`
- Modify: `docs/render-backends.md`, `docs/render-acceptance.md`

**Interfaces:**
- Common options: `--culling cpu|compute`, `--submission instanced|indirect`, `--occlusion off|hzb`, `--frames-in-flight 2|3`; defaults remain `cpu`, `instanced`, `off`, `2`.
- `GpuTimer` returns only completed valid samples; unsupported/disjoint timestamps are `null` plus limitation.
- Compute culling consumes the same `FrameInput` as CPU and produces visible indices/count without changing game state.
- Indirect consumes validated compatible opaque batches; transparent and incompatible draws preserve the existing path.

- [ ] **Step 1: Add failing operation tests**

Verify query ring bounds, no premature readback, device loss, bounded indirect buffers and identical CPU/compute visible IDs for every stress scene. Unsupported modes produce explicit fallback, not a fake compute pass.

- [ ] **Step 2: Implement telemetry and pipeline diagnostics first**

Add named markers for upload, culling, shadows, geometry, sky, effects, post, upscale, UI and present where measurable. Separate cold shader compilation, first-use pipeline creation and steady-state frames; prewarm is not counted as measured gameplay.

- [ ] **Step 3: Implement compute culling independently**

Use bounded input/output buffers and readback only in test diagnostics. Run DX12, Vulkan and WebGPU where supported; GL/WebGL2 retain CPU fallback. Accept only through §3 A/B and visual equivalence.

- [ ] **Step 4: Implement indirect drawing independently**

Generate compatible opaque commands from CPU or accepted compute visible sets. Keep buffer lifetimes bounded and preserve transparent order. Compare draw/submission counts and p95/p99 separately from the compute decision.

- [ ] **Step 5: Evaluate HZB occlusion only for proven overlap**

Use `dense-10000` and a later `occlusion-city`; test camera cuts, resize and newly revealed objects. A slower or unstable path stays off. Mesh shaders and async native queues are not added to the common wgpu path in this task.

- [ ] **Step 6: Verify and commit each accepted technique separately**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/gpu_ab.py --backend dx12 --candidate telemetry
python render-client-rs/tests/gpu_ab.py --backend dx12 --candidate compute
python render-client-rs/tests/gpu_ab.py --backend dx12 --candidate indirect
```

Use commit messages naming only the accepted feature; rejected candidates remain disabled and documented. For the compute-culling commit, stage only its implementation, tests, configuration and measurements:

```bash
git add render-client-rs/crates/wgpu-renderer/src/compute_culling.rs render-client-rs/crates/wgpu-renderer/src/gpu_timer.rs render-client-rs/crates/wgpu-renderer/src/shaders/culling.wgsl render-client-rs/crates/wgpu-renderer/tests/culling_equivalence.rs render-client-rs/tests/gpu_ab.py docs/render-backends.md docs/render-acceptance.md
git diff --cached --check
git commit -m "perf(render): add measured compute culling"
```

Indirect submission uses its own subsequent commit with `indirect.rs`, its tests and reports; telemetry and occlusion are also committed independently.

### Task 10: Ввести technology contract, FXAA/TAA и FSR candidate

**Files:**
- Create: `render-client-rs/crates/client-core/src/frame_resources.rs`, `technology.rs`
- Create: `render-client-rs/crates/client-core/tests/technology.rs`, `motion_vectors.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/technology/mod.rs`, `render-client-rs/crates/wgpu-renderer/src/technology/fxaa.rs`, `render-client-rs/crates/wgpu-renderer/src/technology/taa.rs`, `render-client-rs/crates/wgpu-renderer/src/technology/fsr.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/fxaa.wgsl`, `taa.wgsl`, `fsr/*.wgsl`
- Create: `render-client-rs/tests/temporal_visual_compare.py`
- Create: `render-config/technologies.json`, `docs/render-technologies.md`, `third_party/render-sdk/README.md`
- Modify: `render-client-rs/crates/wgpu-renderer/src/renderer.rs`, `resources.rs`

**Interfaces:**
- Implement §5.2 literally. Resource descriptors contain format/size/lifetime/access semantics, not GPU handles in client-core.
- Configuration selects `technology.chain=baseline|fxaa|taa|fsr`; missing requirements return explicit fallback without substituting one vendor result under another name.
- Motion vectors, jitter, current/previous transforms and history reset are validated before external SDK integration.
- `third_party/render-sdk/README.md` records exact version, source, license, local path and redistribution status for any external code.

- [ ] **Step 1: Add failing manifest/resource/motion tests**

Cover duplicate producers, missing inputs, incompatible formats, resize lifetime, unknown ID, wrong GPU vendor and fallback. Verify current→previous direction, jitter removal, camera cut and disocclusion. DLSS on AMD returns `unsupported`.

- [ ] **Step 2: Implement named resources and registry**

Renderer retains `wgpu::Texture`/buffer ownership. UI stays outside temporal inputs. Baseline projection has no jitter; only temporal paths receive documented jitter.

- [ ] **Step 3: Implement FXAA as minimal adapter proof**

FXAA consumes `sceneColor` and writes `outputColor` without history. Verify initialization failure, resize, shutdown and unchanged UI on native and browser paths that support the pass.

- [ ] **Step 4: Implement TAA as temporal resource proof**

Produce validated depth/motion/jitter/history. Reset on camera cut, resize, reconnect and location transition. Inspect static stability, moving ships, thin geometry, particles, emissive, disocclusion and ghosting.

- [ ] **Step 5: Integrate FSR only as an isolated candidate**

Choose either a license-reviewed WGSL port of the required FSR passes or a supported native SDK adapter; do not mix both in one diff. Record algorithm/SDK version and exact backend support. Compare native, TAA and FSR at identical display resolution, recording render size, VRAM, rendered FPS, p95/p99, ghosting and latency. Frame generation is excluded.

- [ ] **Step 6: Verify disabled build and commit**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/temporal_visual_compare.py --backend dx12 --chain baseline,fxaa,taa,fsr
```

A build without FSR feature has no SDK includes, dynamic loads or unresolved symbols and preserves baseline frames. Inspect sequences rather than one still.

```bash
git add render-client-rs render-config/technologies.json docs/render-technologies.md third_party/render-sdk/README.md
git diff --cached --check
git commit -m "feat(render): add portable temporal technology pipeline"
```

DLSS/RTX receive their own manifest, supported native extension and NVIDIA run only when actually integrated. Until then their rows remain `unsupported` or `unverified`.

### Task 11: Создать deterministic asset/shader/PBR foundation

**Files:**
- Create: `docs/superpowers/specs/2026-11-10-modern-render-foundation-design.md`
- Create: `docs/superpowers/specs/2026-11-10-lighting-post-design.md`
- Create: `docs/superpowers/specs/2026-11-10-animation-vfx-design.md`
- Create: `docs/superpowers/specs/2026-11-10-surface-rendering-design.md`
- Create: `docs/superpowers/specs/2026-11-10-gi-rt-readiness-design.md`
- Create: `docs/render-content.md`
- Create: `render-client-rs/crates/client-core/src/vertex.rs`, `material.rs`, `shader_permutation.rs`
- Create: `render-client-rs/crates/client-core/tests/material.rs`, `shader_permutation.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/materials.rs`, `shader_library.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/pbr.wgsl`, `brdf.wgsl`
- Create: `render-config/materials.json`, `shader-permutations.json`, `quality.json`
- Create: `tools/render_assets/build_assets.py`, `validate_assets.py`, `test_build_assets.py`
- Create: `tools/render_scenes/pbr-spheres.json`, `material-fallbacks.json`
- Create: `render-client-rs/tests/capture_pbr.py`

**Interfaces:**
- `AssetBuildManifest` records source path/hash, generator version, required/used extensions, LODs, texture formats/color spaces; outputs remain under `build/render-assets/`.
- `MaterialLibrary` resolves core metallic-roughness and explicit extension fallback.
- `ShaderLibrary` separates WGSL source dependency hash, naga validation and wgpu pipeline cache.

- [ ] **Step 1: Add failing asset/material tests**

Use GLB fixtures for opaque/mask/blend, missing tangents, two UV sets, sRGB base color/emissive, linear normal/ORM, unsupported required/optional extensions and duplicate content. Reject invalid weights/non-finite factors; optional fallback preserves the object. Reject duplicate permutations and unknown features.

- [ ] **Step 2: Implement deterministic offline validation/build**

Validate with Khronos glTF Validator where available, generate tangents through one importer path, build mipmaps/LOD/meshlets offline and emit classic-index fallback. Record transforms, coordinate conversion and dropped optional extensions.

- [ ] **Step 3: Implement material and WGSL shader libraries**

Parse §5.1 types and bounded permutations. Add naga validation, source dependency hashes, reflection diagnostics and cold/warm cache output. No runtime shader compilation from network content.

- [ ] **Step 4: Render one shared PBR vertical slice**

Render metal/dielectric/roughness spheres and one imported ship/crate with directional light, IBL, base color/normal/ORM/emissive and correct alpha. Keep unlit path selectable. Compare against a reference glTF viewer without requiring pixel identity.

- [ ] **Step 5: Verify native and browser fallback**

Run DX12 and Vulkan full path, then GL/WebGPU/WebGL2 capability rows. Missing optional extension or anisotropy produces documented fallback; unsupported required asset is diagnosed rather than silently rendered incorrectly.

- [ ] **Step 6: Verify and commit**

```bash
python -m unittest tools.render_assets.test_build_assets -v
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/capture_pbr.py --backend dx12
python render-client-rs/tests/capture_pbr.py --backend vulkan
```

Require deterministic rebuild hashes, no runtime asset rebuild, inspected captures and passing space smoke. Do not stage generated binaries.

```bash
git add docs/superpowers/specs/2026-11-10-modern-render-foundation-design.md docs/superpowers/specs/2026-11-10-lighting-post-design.md docs/superpowers/specs/2026-11-10-animation-vfx-design.md docs/superpowers/specs/2026-11-10-surface-rendering-design.md docs/superpowers/specs/2026-11-10-gi-rt-readiness-design.md docs/render-content.md render-client-rs render-config tools/render_assets tools/render_scenes/pbr-spheres.json tools/render_scenes/material-fallbacks.json
git diff --cached --check
git commit -m "feat(render): add validated PBR asset and WGSL foundation"
```

### Task 12: Добавить lighting, shadows, HDR и отключаемый post-processing

**Files:**
- Create: `render-client-rs/crates/client-core/src/light.rs`, `post.rs`, `quality.rs`
- Create: `render-client-rs/crates/client-core/tests/light.rs`, `quality.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/lighting.rs`, `shadow_atlas.rs`, `post_process.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/shadow.wgsl`, `post.wgsl`
- Create: `render-client-rs/crates/wgpu-renderer/tests/shadows.rs`, `post_process.rs`
- Create: `render-client-rs/tests/capture_lighting.py`
- Create: `tools/render_scenes/shadow-cascades.json`, `hdr-post.json`, `many-lights.json`
- Modify: `render-config/quality.json`, `docs/render-content.md`, `docs/render-acceptance.md`

**Interfaces:**
- `LightDescription` supports directional/point/spot, documented units, range/attenuation, color/intensity, shadow policy and layer mask.
- `ShadowAtlas` owns bounded tiles, cascade matrices, update generation and eviction.
- `PostProcess` consumes named resources; bloom stays HDR, tone mapping runs once and UI follows scene post/upscale.

- [ ] **Step 1: Add failing lighting/color/quality tests**

Test ranges, spot cones, stable splits/texel snapping, atlas eviction, shadow matrices, sRGB decode, single output transform and neutral LUT. Reject negative budgets, unknown features and silently unsupported quality.

- [ ] **Step 2: Implement directional light, IBL and CSM**

Add environment irradiance/reflection, 1–4 cascades, PCF and documented bias. Low may reduce cascades/local shadows but not color correctness. Inspect acne, peter-panning, seams and shimmering.

- [ ] **Step 3: Add bounded punctual lights and local atlas**

Measure simple forward first. Clustered/forward+ is added only if `many-lights` proves evaluation cost. Atlas overflow produces documented unshadowed-light fallback.

- [ ] **Step 4: Implement independent HDR post passes**

Add exposure, bounded bloom, tone mapping, identity/color LUT and dithering. Motion blur/DOF remain separate manifests. Verify temporal chains do not tone-map twice and Russian UI is unaffected by exposure.

- [ ] **Step 5: Verify quality/backend matrix and commit**

Run scenes at Low/Medium/High on DX12/Vulkan and reduced GL/WebGL2 where applicable. Record pass GPU times, VRAM and limitations; inspect static/moving captures.

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/capture_lighting.py --backend dx12 --suite all
```

```bash
git add render-client-rs render-config/quality.json docs/render-content.md docs/render-acceptance.md tools/render_scenes/shadow-cascades.json tools/render_scenes/hdr-post.json tools/render_scenes/many-lights.json
git diff --cached --check
git commit -m "feat(render): add scalable PBR lighting and HDR post"
```

### Task 13: Добавить skeletal/morph animation, particles и decals

**Files:**
- Create: `render-client-rs/crates/client-core/src/animation.rs`, `vfx.rs`
- Create: `render-client-rs/crates/client-core/tests/animation.rs`, `vfx_pool.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/skinning.rs`, `particles.rs`, `decals.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/skinned.wgsl`, `morph.wgsl`, `particles.wgsl`, `decals.wgsl`
- Create: `render-client-rs/tests/capture_animation.py`, `capture_vfx.py`
- Create: `tools/render_scenes/skinned-morph.json`, `particles-decals.json`
- Modify: `tools/render_assets/build_assets.py`, `validate_assets.py`

**Interfaces:**
- `AnimationClip` stores immutable channels; `AnimationSampler::sample(time, state)` returns normalized joint TRS and bounded morph weights without gameplay RNG.
- `SkinInstance` owns current/previous palettes, generation and recomputed bounds. Morph precedes skinning.
- `ParticlePool`/`DecalPool` have stable IDs, lifetime, visual seed, materials and transparent ordering. Exhaustion drops low-priority visual work and increments diagnostics.

- [ ] **Step 1: Add failing animation/VFX tests**

Use two bones, one morph and known keyframes. Cover step/linear/cubic sampling, quaternion normalization, loops, blending, joint weights, morph-before-skin, current/previous motion and pool overflow/reset.

- [ ] **Step 2: Implement CPU sampling and validated assets**

Import skins, inverse bind matrices, morph deltas and clips offline. Report unsupported interpolation/accessors. Bound active weights and preserve matching previous pose.

- [ ] **Step 3: Implement shared GPU skinning/morph path**

Upload palettes/morph inputs through bounded buffers, render fixture and recompute conservative bounds. Validate shadows, camera cut, disocclusion and TAA history. Fallback keeps bind pose with visible diagnostic.

- [ ] **Step 4: Implement CPU particles and bounded decals**

Add billboard/flipbook particles, optional ribbons, soft depth and premultiplied/additive blending. Add projector decals with depth/normal rules and lifetime. GPU particles/collision remain separate candidates.

- [ ] **Step 5: Verify and commit**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/capture_animation.py --backend dx12
python render-client-rs/tests/capture_vfx.py --backend dx12
```

Inspect animation shadows, motion vectors, ghosting, transparent edges, decals and saturation. Record per-pass GPU cost/memory.

```bash
git add render-client-rs tools/render_assets tools/render_scenes/skinned-morph.json tools/render_scenes/particles-decals.json
git diff --cached --check
git commit -m "feat(render): add animated geometry and bounded VFX"
```

### Task 14: Добавить terrain, water и vegetation vertical slice

**Files:**
- Create: `render-client-rs/crates/client-core/src/surface.rs`
- Create: `render-client-rs/crates/client-core/tests/surface.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/terrain.rs`, `water.rs`, `vegetation.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/terrain.wgsl`, `water.wgsl`, `vegetation.wgsl`
- Create: `render-client-rs/tests/capture_surface.py`, `surface_stream_tests.py`
- Create: `tools/render_scenes/surface-valley.json`, `water-coast.json`, `vegetation-density.json`
- Modify: `render-config/quality.json`, `docs/render-content.md`, `docs/render-acceptance.md`

**Interfaces:**
- `SurfaceDescription` references heightfields, weight maps, tiles, water volumes and vegetation patches by stable content IDs. Render geometry never becomes collision implicitly.
- Terrain LOD uses hysteresis and documented skirt/morph behavior. Vegetation placement uses visual deterministic RNG.
- Water always has probe reflection, depth fade/Fresnel and bounded waves; SSR/RT/FFT are not baseline.

- [ ] **Step 1: Add failing surface/quality tests**

Cover tile bounds, LOD hysteresis, stitching, invalid heights, missing weights, deterministic placement and budgets. Water tests cover depth fade, above/below policy and reflection fallback.

- [ ] **Step 2: Implement small heightfield terrain**

Build indexed tiles offline, render splat materials, CSM and LOD. Choose skirts or geomorphing from inspected results and document the choice. Keep collision source separate.

- [ ] **Step 3: Implement complete cheap water fallback**

Render normal waves, Fresnel, depth color/fade and valid-depth foam. Probe reflections are default; SSR later blends to probes on misses.

- [ ] **Step 4: Implement instanced vegetation and wind**

Add density tiers, alpha-mask shadows, LOD/impostors and bounded instances. Preserve current/previous motion for TAA. Test popping, overdraw and shadow cost.

- [ ] **Step 5: Verify and commit**

Run Low/Medium/High captures and A/B for terrain/water/vegetation independently and combined. Existing SPACE smoke remains unchanged.

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/capture_surface.py --backend dx12 --suite all
```

```bash
git add render-client-rs render-config/quality.json docs/render-content.md docs/render-acceptance.md tools/render_scenes/surface-valley.json tools/render_scenes/water-coast.json tools/render_scenes/vegetation-density.json
git diff --cached --check
git commit -m "feat(render): add scalable terrain water and vegetation"
```

### Task 15: Добавить GI/reflections/volumetrics и RT-ready lifecycle

**Files:**
- Create: `render-client-rs/crates/client-core/src/environment.rs`, `volumetrics.rs`, `ray_scene.rs`
- Create: `render-client-rs/crates/client-core/tests/ray_scene.rs`, `environment.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/probes.rs`, `ambient_occlusion.rs`, `volumetric_fog.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/shaders/ambient_occlusion.wgsl`, `volumetric_fog.wgsl`
- Create: `render-client-rs/tests/capture_gi.py`, `ray_lifecycle.py`
- Create: `tools/render_scenes/gi-interior.json`, `volumetric-fog.json`, `rt-lifecycle.json`
- Modify: `render-config/quality.json`, `render-config/technologies.json`, `docs/render-technologies.md`, `docs/render-content.md`

**Interfaces:**
- Implement §5.4 descriptions. `prepare_ray_scene` returns deterministic operations and rejects stale/unloaded geometry without wgpu handles.
- `ProbeLibrary` supplies always-available environment fallback.
- AO and volumetrics are independent half/full-resolution quality passes with history reset.
- Production renderer contains no fake RT pass and no required `experimental-rt` feature.

- [ ] **Step 1: Add failing lifecycle/fallback tests**

Cover static geometry reuse, transform-only update, skinned/morphed policy, fractured replacement, eviction, floating origin, stale generation, materials and opacity. Probes remain valid with RT/SSR/volumetrics disabled.

- [ ] **Step 2: Implement neutral ray-scene preparation and capability reporting**

Generate operations from the same geometry/material/residency data as raster. Report `experimental-ray-query` only when actually exposed by pinned wgpu; do not relabel it as production RT pipeline support.

- [ ] **Step 3: Implement probes and measured AO**

Add environment irradiance/reflection and baked inputs. Implement SSAO/GTAO after depth/normal validation; composite without darkening emissive/UI. Compare disabled/half/full and preserve probes-only fallback.

- [ ] **Step 4: Evaluate SSR and froxel volumetrics independently**

SSR blends to probes on screen edges/disocclusion/low confidence. Fog uses bounded volume dimensions, depth slices, light budgets and history reset. Height fog remains cheap fallback.

- [ ] **Step 5: Isolate any RT spike from production**

A ray-query experiment requires its own `experimental-rt` compile feature, design review and captures. It is never enabled by quality preset or advertised as RTX. A full DXR/Vulkan pipeline requires a separate native-extension plan.

- [ ] **Step 6: Verify and commit**

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/capture_gi.py --backend dx12
python render-client-rs/tests/ray_lifecycle.py
```

Commit probes, AO, volumetrics and any accepted experimental spike separately. Record unsupported/unverified rows honestly.

```bash
git add render-client-rs render-config/quality.json render-config/technologies.json docs/render-technologies.md docs/render-content.md tools/render_scenes/gi-interior.json tools/render_scenes/volumetric-fog.json tools/render_scenes/rt-lifecycle.json
git diff --cached --check
git commit -m "feat(render): add scalable GI and RT scene readiness"
```

### Task 16: Добавить bounded world streaming и authored destruction

**Files:**
- Create: `docs/superpowers/specs/2026-11-10-world-streaming-design.md`
- Create: `render-client-rs/crates/client-core/src/world_stream.rs`, `destruction.rs`
- Create: `render-client-rs/crates/client-core/tests/world_stream.rs`, `destruction.rs`
- Create: `render-client-rs/crates/wgpu-renderer/src/residency.rs`
- Create: `render-client-rs/crates/native/src/asset_io.rs`
- Create: `render-client-rs/crates/web/src/asset_io.rs`
- Create: `render-client-rs/tests/streaming_soak.py`, `destruction.py`
- Create: `tools/render_scenes/streaming-route.json`, `destruction.json`, `streaming-cells/*.json`
- Modify: `render-config/quality.json`, `docs/render-content.md`, `docs/render-acceptance.md`

**Interfaces:**
- Every completion carries `id + content_hash + generation`; stale, duplicate, cancelled and failed requests have explicit outcomes.
- Native/web asset I/O adapters produce immutable ready data; renderer owns upload and residency.
- `DestructionState { object_id, variant_id, fracture_seed, transform, generation }` selects authored variants; gameplay damage/physics stay outside renderer.

- [ ] **Step 1: Add failing streaming/destruction tests**

Use fake I/O with latency, failure and out-of-order completion. Cover deduplication, cancellation, stale generation, eviction during upload, budget pressure, reconnect/device loss, intact→fractured→debris and repeated-state idempotence.

- [ ] **Step 2: Implement bounded worker loading**

Native loads local JSON/GLB/KTX2 through workers; browser uses bounded fetch/decode. Workers do not call `wgpu::Device` or `Queue`; render owner performs upload.

- [ ] **Step 3: Implement camera-prioritized residency/eviction**

Use distance, route, visibility and gameplay-critical flags. Enforce RAM/VRAM/mesh/texture budgets and upload bytes per frame. Late cells never overwrite newer generation.

- [ ] **Step 4: Integrate floating origin and fracture variants**

Rebase render coordinates without changing saved world positions or IDs. Swap authored fractured assets, update ray operations and bound debris lifetime. Runtime boolean fracture and renderer rigid-body physics are excluded.

- [ ] **Step 5: Run route soak/failure injection and commit**

Traverse route with teleports, fast motion, reconnect, resize and origin crossings. Inject slow/failed/out-of-order loads and budget exhaustion. Require bounded memory/queues, no stale assets and no accumulating warm p95 hitch.

```bash
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/streaming_soak.py --backend dx12
python render-client-rs/tests/destruction.py --backend dx12
```

```bash
git add docs/superpowers/specs/2026-11-10-world-streaming-design.md render-client-rs render-config/quality.json docs/render-content.md docs/render-acceptance.md tools/render_scenes/streaming-route.json tools/render_scenes/destruction.json tools/render_scenes/streaming-cells
git diff --cached --check
git commit -m "feat(render): add bounded world streaming and destruction states"
```

### Task 17: Выполнить сквозную оптимизацию сцены, памяти и глубины мира

**Files:**
- Modify only measured paths in `render-client-rs/crates/client-core/**`, `wgpu-renderer/**`, `native/**`, `web/**`
- Create: `tools/render_scenes/deep-space.json`, `near-debris.json`, `floating-origin.json`, `occlusion-city.json`
- Modify: `docs/render-backends.md`, `docs/render-acceptance.md`

**Interfaces:**
- `LodPolicy` selects Full/Sprite/Impostor by projected size with hysteresis; hit testing retains domain IDs.
- `RenderArena`/`InstancePool` reuse bounded CPU storage; peak capacity is reported.
- `FloatingOrigin` shifts only render coordinates; `DepthConvention` documents clip range, reversed depth, near/far and precision.
- `DrawBatchKey` contains mesh/material/pass state and preserves transparent order.

- [ ] **Step 1: Add failing operation tests for each selected optimization**

Cover LOD hysteresis/exceptions, pool capacity/reset, origin relative distances, reversed-Z clear/compare/motion/HZB and incompatible batch states. Occlusion includes newly revealed objects and camera cuts.

- [ ] **Step 2: Optimize CPU preparation/allocation only where profiled**

Introduce reusable buffers, stable keys and bounded pools in shared code. Compare allocations, p95/p99 and memory; do not shrink capacity if it causes regrowth.

- [ ] **Step 3: Add LOD, impostors and render-distance policy**

Use full geometry near, simplified meshes mid-distance and sprites far away. Include planets, ships and debris; preserve targeting silhouettes and inspect popping/seams/sorting.

- [ ] **Step 4: Add floating origin and coherent depth precision**

Validate large translations and closed-route return. Test reversed-Z through shadows, SSR, volumetrics, HZB and temporal passes before enabling by capability. Preserve independent sky parallax; near debris uses actual depth.

- [ ] **Step 5: Evaluate occlusion only for dense overlap**

Keep CPU frustum/distance baseline. Accept HZB only in measured `occlusion-city`/equivalent scenes with conservative camera-cut/resize fallback. Unsupported backends report optional-off rather than approximate visibility.

- [ ] **Step 6: Verify and commit one accepted technique at a time**

```bash
cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check
cargo clippy --manifest-path render-client-rs/Cargo.toml --workspace --all-targets -- -D warnings
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python render-client-rs/tests/backend_matrix.py --suite ab
```

Use separate commits for pools, batching, LOD/impostors, floating origin and occlusion. Each includes only its measured source paths, scene fixture, operation tests, raw A/B and visual acceptance; rejected changes stay out of defaults.

```bash
git add render-client-rs tools/render_scenes/deep-space.json tools/render_scenes/near-debris.json tools/render_scenes/floating-origin.json tools/render_scenes/occlusion-city.json docs/render-backends.md docs/render-acceptance.md
git diff --cached --check
git commit -m "perf(render): optimize measured scene bottlenecks"
```

If several techniques are accepted, split the listed paths into their respective commits instead of using the combined message.

### Task 18: Запустить полную matrix, soak и обновить документацию

**Files:**
- Create: `tools/render_matrix.py`, `tools/test_render_matrix.py`
- Modify: `render-client-rs/tests/compare_reference.py`, `render-client-rs/tests/backend_matrix.py`
- Modify: `render-config/technologies.json`, `render-config/quality.json`
- Modify: `docs/render-backends.md`, `docs/render-technologies.md`, `docs/render-content.md`
- Modify: `docs/PERFORMANCE.md`, `docs/render-acceptance.md`, `ARCHITECTURE.md`, `AGENTS.md`, `docs/INDEX.md`, `docs/ROADMAP.md`

**Interfaces:**
- `python tools/render_matrix.py --client rust-native --backend dx12 --suite standard --output build/render-matrix/...` runs scenes sequentially, archives raw JSON/text/screenshots and writes `summary.json`.
- Suites: `smoke`, `standard`, `ab`, `technology`, `surface`, `streaming`, `soak`, `transport`, `reference-parity`.
- Statuses: `pass`, `regression`, `inconclusive`, `unsupported`, `unverified`, `failed`.
- Reports preserve asset/quality hashes, technology manifests, versions, fallback reasons, rendered/presented FPS and latency.

- [ ] **Step 1: Write failing matrix-runner tests**

Test sequential ownership, unique ports, metadata mismatch, timeout/p95 stop, raw preservation and cleanup after failure. Add asset/quality mismatch, DLSS-on-AMD unsupported, streaming failure and rendered/presented separation.

- [ ] **Step 2: Implement runner from existing benchmark tools**

Reuse `render_benchmark.py`, reference comparators and `render_report.py`; do not duplicate percentile logic. Keep `domainAiSimulated=false` for snapshot-only scenes and isolate transport boundary tests from GPU limits.

- [ ] **Step 3: Run reference-parity and functional gates**

Compare Rust against DX12/OpenGL reference for SPACE, combat, PLANET, FACILITY, empty/non-empty activities, dialogue, market, landing/takeoff, reconnect, resize, theme and sky. Run native DX12/Vulkan/GL and browser WebGPU/WebGL2 rows with their actual reduced capabilities.

- [ ] **Step 4: Run standard and soak matrices**

At minimum run `typical-30`, `mixed-1000`, `dense-10000`, `planet-100k`, `dense-sky`, `near-debris`, `floating-origin`. Report rendered/presented FPS, p50/p95/p99, 1% low, GPU p95 where available, latency, draws, instances, RAM/VRAM, transport and limitations.

- [ ] **Step 5: Run technology and temporal matrices**

Compare baseline, FXAA, TAA and implemented FSR modes at identical display resolution/routes. Include static/moving captures, thin/skinned/morph geometry, particles, emissive, transparency, disocclusion, camera cuts, resize, UI and exposure. DLSS/RTX remain unverified until independently passed.

- [ ] **Step 6: Run modern content and streaming matrices**

At Low/Medium/High run PBR, shadows, HDR, many lights, animation, VFX, surface, GI, fog and ray lifecycle where implemented. Verify color spaces, fallbacks, motion, transparency, LOD seams and resolved quality. Streaming repeats route/teleport/failure/destruction with memory/queue/residency/hitch reports.

- [ ] **Step 7: Decide reference retirement from evidence**

Only after all required native/browser functional gates, performance acceptance and a clean soak, mark `render-dx12` and `:render-lwjgl` as legacy candidates. Removal is a separate commit and task; any failing required row keeps them supported. Never remove sources merely because the new architecture looks cleaner.

- [ ] **Step 8: Update durable documentation and verify**

`docs/render-backends.md` becomes the build/run/capability entry point. `docs/render-technologies.md` records manifests/resources/SDK licenses. `docs/render-content.md` records asset semantics, quality, streaming and destruction. `ARCHITECTURE.md` and `AGENTS.md` reflect only stable implemented behavior.

```bash
JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot" ./gradlew.bat :render-api:check :render-bridge:check :render-lwjgl:check --console=plain
"C:\Program Files\CMake\bin\ctest.exe" --test-dir render-dx12/build -C Debug --output-on-failure
cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check
cargo clippy --manifest-path render-client-rs/Cargo.toml --workspace --all-targets -- -D warnings
cargo test --manifest-path render-client-rs/Cargo.toml --workspace
python -m unittest tools.test_render_benchmark tools.test_render_matrix -v
python tools/render_matrix.py --client rust-native --backend dx12 --suite smoke --output build/render-matrix/final-dx12
python tools/render_matrix.py --client rust-native --backend vulkan --suite smoke --output build/render-matrix/final-vulkan
python tools/render_matrix.py --client rust-native --backend gl --suite smoke --output build/render-matrix/final-gl
python tools/render_matrix.py --client rust-native --backend dx12 --suite technology --output build/render-matrix/final-technology
python tools/render_matrix.py --client rust-native --backend dx12 --suite surface --output build/render-matrix/final-surface
python tools/render_matrix.py --client rust-native --backend dx12 --suite streaming --output build/render-matrix/final-streaming
npm --prefix render-client-rs/web-shell run test:e2e
git diff --check
```

Finish with Gradle/Node/native/browser cleanup and free ports. Commit source/docs separately from generated reports.

```bash
git add tools/render_matrix.py tools/test_render_matrix.py render-client-rs render-config docs/render-backends.md docs/render-technologies.md docs/render-content.md docs/PERFORMANCE.md docs/render-acceptance.md ARCHITECTURE.md AGENTS.md docs/INDEX.md docs/ROADMAP.md
git diff --cached --check
git commit -m "docs(render): record unified client matrix and measured limits"
```

---

## Рекомендуемый порядок выполнения

```text
1. Reference correctness + fresh baseline
2. Общие metrics + stress scenes
3. Rust workspace + schema-v1 protocol compatibility
4. Pure client-core + native TCP/snapshot parity
5. Единый wgpu renderer + native DX12 vertical slice
6. Native functional/visual/performance parity
7. DX12/Vulkan/OpenGL matrix + native default + soak
8. Тот же Rust renderer в WASM: WebGPU + WebGL2 fallback
9. Telemetry → compute culling → indirect → measured occlusion gate
10. Named resources → FXAA → TAA → FSR candidate; vendor SDK отдельно
11. Offline assets + WGSL/material contracts + PBR slice
12. Lighting + CSM/local shadows + HDR/post + quality resolution
13. Skeletal/morph + previous pose + particles/decals
14. Terrain + water + vegetation
15. Probes/AO → SSR/volumetrics gates → neutral RT lifecycle
16. Bounded streaming + floating origin + authored destruction
17. Shared pools / LOD / impostors / depth / measured occlusion
18. Full reference/native/browser/content/technology matrix → retirement decision
```

Следующая рабочая сессия начинается с **Task 1**, затем **Task 2** и **Task 3**. До protocol parity нельзя сравнивать кадры, а до functional/visual parity нельзя удалять reference clients. Производительность оценивается на одинаковых сценах и фактически выбранном backend-е, а не по названию Rust, wgpu или API.
