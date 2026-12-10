# Аудит Rust-рендерера — 2026-12-10

Ветка: `agent/render-clippy` (main `f896e676`).
Область: `render-client-rs/crates/wgpu-renderer` (`oncraft-wgpu-renderer`), его
unit-тесты и integration-пробы. Kotlin-модули, сеть, race, destruction,
streaming, AI, ECS и скрипты не изменялись.

Цель волны: убрать накопленный clippy-долг в
`cargo clippy -p oncraft-wgpu-renderer --all-targets --no-deps -- -D warnings`
и провести узкий аудит горячего пути рендерера. Это не feature-волна: рендер-граф,
шейдеры, формат пикселей, публичный API и значения по умолчанию не менялись.

## 1. Сводка

| Метрика | До | После |
|---|---:|---:|
| Clippy-диагностики (`--all-targets`, `-D warnings`) | **59** | **0** |
| Unit-тесты `oncraft-wgpu-renderer` | 446 passed | **448 passed** |
| Падения тестов | 0 | 0 |
| `cargo fmt --check` | pass | pass |

Пояснение к «до»: первый запуск с падающей lib показывал **33** диагностики
(в брифе было 35). Cargo не успевает собрать integration-test targets, пока
lib не компилируется, поэтому после исправления первых 33 открылись ещё
**26** старых диагностик в `tests/` — суммарно **59**. Это тот же долг, а не
новые ошибки: ни одна диагностика не появилась из-за правок этой волны.

Реальных дефектов (overflow, неверная конверсия, panic, утечка) линтеры не
нашли. Один линт (`neg_cmp_op_on_partial_ord`) касался NaN-контракта сравнения
`f32`; поведение было корректным, но неочевидным, поэтому оно переписано
эквивалентно и закреплено regression-тестом.

## 2. Clippy: распределение диагностик

| Линт | Кол-во | Как исправлено |
|---|---:|---|
| `too_many_arguments` | 5 | 2 внутренних `pub(crate)` — параметры собраны в `CsmCamera` / `WaterFrameInputs`; 3 публичных API оставлены с `#[allow]` и комментарием (смена сигнатуры сломала бы публичный контракт) |
| `assertions_on_constants` | 13 | перенесены в `const { assert!(..) }` (compile-time проверка констант) |
| `clone_on_copy` | 15 | `.clone()` на `CameraFrame` заменён на копию |
| `chunks_exact_to_as_chunks` | 11 | `chunks_exact(4/3)` → `as_chunks::<4/3>()` |
| `manual_is_multiple_of` | 4 | `% n == 0` → `is_multiple_of(n)` |
| `bool_assert_comparison` | 2 | `assert_eq!(false, x)` → `assert!(!x)` |
| `needless_range_loop` | 1 | итерация по массиву `sum` |
| `unnecessary_map_or` | 1 | `map_or(true, ..)` → `is_none_or(..)` |
| `manual_range_contains` | 1 | `depth >= 0.0 && depth < LIMIT` → `(0.0..LIMIT).contains(&depth)` |
| `approx_constant` | 1 | десятичный литерал → `f64::consts::FRAC_1_SQRT_2` (бит-в-бит то же значение) |
| `neg_cmp_op_on_partial_ord` | 1 | `!(a > b)` → `partial_cmp(..) != Some(Greater)` (NaN-контракт сохранён) |
| `excessive_precision` | 1 | `3.138390` → `3.138_39` |
| `useless_vec` | 1 | `vec![..].repeat(4)` → `[..].repeat(4)` |
| `let_and_return` | 1 | возврат tail-выражения |
| `map_all_any_identity` | 1 | `.map(..).all(identity)` → `.all(..)` |

`#[allow]` стоит только на трёх публичных функциях, и у каждого есть
комментарий: `cloud::cloud_uniform`, `WgpuRenderer::render_with_pbr_and_terrain_hdr_particles_options`,
`ui_kit::draw_text_at`. Для них параметры — это публичный контракт, а
группировка в struct изменила бы API. Два внутренних случая
(`ShadowRenderer::prepare`, `WaterRenderer::prepare`) параметризованы
структурами без изменения поведения.

## 3. Находки аудита

| Severity | Файл | Находка | Действие |
|---|---|---|---|
| Medium | `src/pbr.rs` | При `motion_vectors = false` (путь по умолчанию) для каждого draw всё равно собирался `VelocityInstance` (`material.uniform()`, две матрицы) и пушился в `velocity_cube/sphere`, хотя буферы читаются только при включённых motion vectors. | **fixed**: velocity-запись строится только внутри `if motion_vectors`; cube/sphere instance, shadow caster и `prev_*_models` обновляются как раньше. |
| Low | `src/pbr.rs` | Восемь `Vec::new()` на кадр перераспределялись по мере роста. | **fixed (partial)**: ёмкости предвыделены по числу draw; velocity-векторы получают ёмкость только при запрошенных motion vectors. Переиспользование скретч-буферов вынесено в deferred. |
| Low | `src/culling.rs` | `cull_instances` возвращает новый `Vec` на каждый вызов (PBR, ships, vegetation). | **deferred**: нужен `*_into`/scratch-вариант в общем API трёх путей; затрагивает владение результатом в vegetation placement. |
| Medium | `src/vegetation.rs` | `place_vegetation_with_cache_and_frustum` каждый кадр собирает `candidates`, сортирует их, аллоцирует `culled.instances` и `placement.instances`. | **deferred**: `RENDER-PERF.md` §5.2 уже фиксирует, что CPU submit Crysis-сцены доминируется LRU-перестройкой terrain-мешей; без release-профиля и scratch-дизайна менять сортировку/владение рискованно. |
| Low | `src/renderer.rs` | `pack_body` вызывается до 7 раз на тело; на кадр строятся 6 `Vec` тел и `BTreeMap` центров. | **deferred**: тел десятки, выигрыш мал; объединение проходов усложняет чтение большого кадра. |
| Low | `src/renderer.rs` | Компаратор сортировки `cloud_bodies` заново считает `length_squared` на каждое сравнение. | **deferred**: список облачных тел ограничен `MAX_CLOUD_BODIES`; предвычисление дистанции — отдельная микроправка. |
| Low | `src/renderer.rs` + `src/gpu_timing.rs` | При включённых GPU-таймерах на кадр создаётся `Vec<String>` и по `String` на узел графа. | **deferred**: кольцо таймеров хранит подписи между кадрами, а `FrameTimings.gpu_pass_ms` — `BTreeMap<String, f64>`; переход на `&'static str` всё равно аллоцирует при сэмпле и меняет внутренний контракт. Opt-in диагностика, не влияет на обычный кадр. |
| Low | `src/water.rs` | Сетка воды пересобирается и загружается каждый кадр. | **deferred**: это анимация волн, не лишняя работа; индексы уже кэшируются по `grid_quads`. |
| Info | `src/renderer.rs`, `src/pbr.rs`, `src/water.rs`, `src/terrain_render.rs`, `src/shadow.rs` | Повторного создания bind group на кадр не найдено: группы создаются при инициализации или при смене размера/формата (`water` depth group — лениво и один раз). | — |
| Info | `src/gpu_timing.rs`, `src/hiz.rs`, `src/pbr.rs` | Неограниченного роста не найдено: кольцо таймеров — 6 слотов, output capacity culling ограничена (32768 vegetation / 512 PBR), набор frame graph фиксирован по битовой маске. | — |

## 4. Безопасные оптимизации

1. **PBR velocity work только по запросу** (`src/pbr.rs`).
   На пути по умолчанию больше не вычисляется material uniform и не
   форматируется velocity-запись на каждый draw. Порядок cube/sphere
   инстансов, shadow casters и `prev_*_models` не изменился, поэтому
   цветовой и глубинный проходы байт-совместимы.
2. **Предвыделение PBR-батчей** (`src/pbr.rs`).
   Восемь списков получают ёмкость `upload.len()` (velocity — только при
   motion vectors), что убирает геометрический рост/realloc. Сами аллокации
   остаются; их устранение требует persistent scratch-полей и вынесено в
   deferred.

Эквивалентность подтверждена пробами из §6, в частности
`motion_gpu_probe::disabled_path_and_depth_prepass_are_byte_identical`
(0/307200 отличий) и `pbr_gpu_culling_gpu_probe` (CPU vs GPU — 0 пикселей).

## 5. Тесты

Добавлены два unit-теста в `src/water.rs`:

* `diagonal_wave_direction_keeps_the_exact_constant` — фиксирует, что замена
  десятичного литерала на `FRAC_1_SQRT_2` не сдвинула диагональ волны и
  направление осталось единичным;
* `smoothstep_rejects_unordered_or_non_finite_inputs` — фиксирует
  NaN/бесконечность/инвертированные границы после переписывания
  `!(edge1 > edge0)` на `partial_cmp`.

Итог `cargo test -p oncraft-wgpu-renderer`: **448 passed, 0 failed,
46 ignored** (было 446 passed; +2 новых теста). Отдельных регрессионных
тестов для чисто стилевых линтов не добавлялось — их покрывают существующие
тесты (`model_asset::mip_chain_averages_two_by_two_blocks`,
`terrain_texture` default layers/normals, cloud profiles и т.д.).

## 6. Проверки

Выполнено в `render-client-rs`:

```powershell
cargo fmt --check
cargo clippy -p oncraft-wgpu-renderer --all-targets --no-deps -- -D warnings   # exit 0
cargo test -p oncraft-wgpu-renderer                                           # exit 0
```

GPU-пробы (`RUST_MIN_STACK=33554432`, `--ignored --nocapture --test-threads=1`,
реальный Vulkan-адаптер):

| Проба | Результат | Пиксели |
|---|---|---|
| `pbr_gpu_probe` | 1 passed | reference changed pixels: 9524 |
| `hiz_occlusion_gpu_probe` | 1 passed | control frame-to-frame: **0**; frustum vs Hi-Z: **0** |
| `pbr_hiz_occlusion_gpu_probe` | 1 passed | frustum vs PBR Hi-Z: **0** |
| `pbr_gpu_culling_gpu_probe` | 1 passed | CPU vs GPU: **0** |
| `vegetation_gpu_culling_gpu_probe` | 1 passed | CPU vs GPU: **0** |
| `motion_gpu_probe` | 5 passed | depth prepass: **0/307200**; ship-region luma error −17.3 %; velocity at ship centre `[-0.00719, -0.00088]` valid 1 |
| `taa_gpu_probe` | 1 passed | edges 1063 → 953 (−10.3 %); camera cut stale 25/307200, luma Δ 0.00; 16 km и HDR стабильны |

Все пробы завершились с кодом 0. Пробы — `#[ignore]`, в обычный CI-гейт не
входят.

## 7. Deferred (с причиной)

* `culling::cull_instances` + scratch-переиспользование в PBR/ships/vegetation:
  общий API и владение результатом; нужен отдельный дизайн.
* vegetation per-frame candidates/sort: требует release-профиля; текущий
  bottleneck по `RENDER-PERF.md` — LRU terrain-мешей.
* группировка `pack_body` по телам в `renderer.rs`: малый N, риск для
  читаемости большого кадра.
* предвычисление дистанции в сортировке облаков: микроправка, ограниченный N.
* GPU-timing подписи без per-frame `String`: меняет внутренний контракт
  ring/`FrameTimings`; opt-in путь.
* persistent scratch-векторы PBR: восемь полей состояния; безопасный subset
  (предвыделение) уже применён.

## 8. Границы изменения

Публичный API, версии схем, render contract и шейдеры не менялись. Изменены
только внутренние сигнатуры `pub(crate)` (`CsmCamera`, `WaterFrameInputs`),
тестовые хелперы и сами линт-исправления. Kotlin-код и другие Rust-крейты не
затронуты.
