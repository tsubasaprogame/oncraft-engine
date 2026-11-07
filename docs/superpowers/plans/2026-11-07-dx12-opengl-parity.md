# DX12 OpenGL Parity Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task in the current session. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Перенести весь runtime-срез `render-lwjgl` в нативный `render-dx12`: фон, тела, локации, бой, interactions, ввод и используемые WAV.

**Architecture:** Существующий JSON Lines/TCP и D3D12 renderer расширяются без изменений JVM-модулей. Чистые C++ presentation/input/timeline компоненты отделены от GPU; Direct2D/DirectWrite/WIC формируют 2D overlay, XAudio2 воспроизводит существующие WAV.

**Tech Stack:** C++17, Direct3D 12, HLSL, Direct2D, DirectWrite, WIC, XAudio2, Win32, Winsock2, nlohmann/json, CMake/MSVC, Python 3.

## Global Constraints

- Изменять только `render-dx12` и документацию; `render-api`, `render-bridge`, `render-lwjgl`, домен и исходный `C:\Users\User\IdeaProjects\oncraft` не менять.
- Рабочая копия: `C:\Users\User\Documents\Kimi\Workspaces\телеграмм\oncraft-dx12`, ветка `dx12-render-client`.
- Не использовать подагентов. Не задавать вопросы в auto mode.
- Каждый production defect/behavior сначала получает failing test; после зелёного критерия — отдельный коммит.
- Не использовать массовый `git add`; только явные пути. Не добавлять существующие изменения `render-dx12/build.ps1`, `render-dx12/third_party/nlohmann/json.hpp` и `probe-result.txt`.
- CMake: `"/c/Program Files/CMake/bin/cmake.exe"`. Gradle: `JAVA_HOME=C:\Users\User\.jdks\ms-21.0.12.1`.
- Перед пересборкой закрыть запущенный `oncraft-render-dx12.exe`; тестовые скрипты сами останавливают свои процессы.
- Не заявлять пиксельный паритет или слышимость аудио без фактической проверки.

## Структура файлов

- `src/scene/Snapshot.h` — полный контракт снапшота.
- `src/net/RenderCommand.*` — все команды и optional поля.
- `src/presentation/LocationPresentation.*` — заголовки, facilities, landing.
- `src/presentation/CombatPresentation.*` — HUD, pips, targets, beams.
- `src/presentation/InteractionPresentation.*` — dialogue/activity model, layout, palettes.
- `src/input/GameInput.*` — location/combat/modal state и преобразование событий в команды.
- `src/timeline/CombatTimelines.*` — volley/destruction/audio timing.
- `src/dx/TextureLoader.*` — WIC PNG.
- `src/dx/SkyRenderer.*` — panorama/nebula/stars HLSL и GPU resources.
- `src/dx/OverlayRenderer.*` — Direct2D/DirectWrite bitmap и D3D12 overlay quad.
- `src/audio/AudioEngine.*` — XAudio2 WAV voices и spatial mapping.
- `assets/render/*` — копии PNG/CSV OpenGL resources и license.
- `tests/*` — unit fixtures и живые/визуальные сценарии.

---

### Task 1: Полный snapshot и команды

**Files:**
- Modify: `render-dx12/src/scene/Snapshot.h`
- Modify: `render-dx12/src/net/RenderCommand.h`
- Modify: `render-dx12/src/net/RenderCommand.cpp`
- Test: `render-dx12/tests/protocol_tests.cpp`
- Test: `render-dx12/tests/scene_tests.cpp`

**Interfaces:**
- Produces: полные `Snapshot`, `Combat`, `Interaction`, `Facility`, `Weapon`, `ModuleState`; `RenderCommand{kind, slotIndex, targetId, sessionId, choiceId}` и factory для всех 16 команд.

- [ ] **Step 1: Добавить failing protocol fixture.** Разобрать snapshot с combat, modules/weapons, facilities/pendingLanding, dialogue/activity/reward; проверить значения и null optional. Сериализовать `SET_WEAPON_TARGET`, `CHOOSE_DIALOGUE`, `CHOOSE_ACTIVITY`, `ACCEPT_ACTIVITY` и проверить отсутствие null-полей в JSON.
- [ ] **Step 2: Собрать tests.** Run: `"/c/Program Files/CMake/bin/cmake.exe" --build render-dx12/build --config Debug --target oncraft-dx12-scene-tests oncraft-dx12-protocol-tests && ./render-dx12/build/Debug/oncraft-dx12-scene-tests.exe && ./render-dx12/build/Debug/oncraft-dx12-protocol-tests.exe`. Expected: компиляционная ошибка на отсутствующих полях/factories.
- [ ] **Step 3: Перенести DTO из `RenderContract.kt`.** Использовать `double` для numeric JSON, `std::optional` для nullable scalar/object, пустые vector/string для отсутствующих arrays/IDs; `from_json` проверяет `contains` и `is_null` у optional.
- [ ] **Step 4: Повторить tests.** Expected: прежние scene/protocol assertions и новый fixture PASS.
- [ ] **Step 5: Запустить bridge regression.** Run: `./render-dx12/build/Debug/oncraft-dx12-bridge-tests.exe && python render-dx12/tests/live_probe.py`. Expected: bridge 1/1, живой snapshot без parsing error.
- [ ] **Step 6: Commit.** `feat(dx12): полный snapshot и команды OpenGL` с явными путями Task 1.

### Task 2: Presentation, ввод и timelines

**Files:**
- Create: `render-dx12/src/presentation/LocationPresentation.h/.cpp`
- Create: `render-dx12/src/presentation/CombatPresentation.h/.cpp`
- Create: `render-dx12/src/presentation/InteractionPresentation.h/.cpp`
- Create: `render-dx12/src/input/GameInput.h/.cpp`
- Create: `render-dx12/src/timeline/CombatTimelines.h/.cpp`
- Create: `render-dx12/tests/presentation_tests.cpp`
- Modify: `render-dx12/CMakeLists.txt`

**Interfaces:**
- Produces: `LocationModel presentLocation(const Snapshot&)`; `CombatModel presentCombat(const Snapshot&, const InputState&, const TimelineSample&)`; `InteractionModel presentInteraction(const Snapshot&, InteractionState&)`; `std::vector<RenderCommand> GameInput::onKey/onMouse/completeLanding`; `CombatTimelines::offer/sample`.

- [ ] **Step 1: Написать failing tests по правилам Kotlin.** Проверить nearest landing target, запрет повторного COMPLETE_LANDING, facility 1..9, ARM_ALL только реальных weapons, START_COMBAT перед SET_WEAPON_TARGET, clear targets sorted, ACK gate, F2, focus/scroll, landing 90 ticks, beam age 0..8, destruction один раз на HP `>0 → <=0`.
- [ ] **Step 2: Build/run.** Expected: отсутствующие targets/files дают FAIL до реализации.
- [ ] **Step 3: Реализовать чистые модели без Win32/D3D.** Портировать формулы `LocationInputController.kt`, `CombatInputController.kt`, `InteractionInputController.kt`, `CombatPresentation.kt`, `VolleyTimeline.kt`, `CombatDestructionTimeline.kt`; timestamp использовать `std::int64_t` наносекунды.
- [ ] **Step 4: Build/run все native tests.** Expected: presentation PASS и прежние scene/protocol/bridge PASS.
- [ ] **Step 5: Commit.** `feat(dx12): presentation, ввод и боевые timelines`.

### Task 3: Панорама, небулы и звёзды

**Files:**
- Create: `render-dx12/src/dx/TextureLoader.h/.cpp`
- Create: `render-dx12/src/dx/SkyRenderer.h/.cpp`
- Create: `render-dx12/src/scene/StarCatalog.h/.cpp`
- Create: `render-dx12/shaders/sky.hlsl`
- Create: `render-dx12/shaders/star.hlsl`
- Create: `render-dx12/tests/star_catalog_tests.cpp`
- Copy: OpenGL `space-panorama.png`, `nebula-cyan.png`, `nebula-violet.png`, `stars.csv`, `star-catalog-license.md` → `render-dx12/assets/render/`
- Modify: `render-dx12/src/dx/Renderer.*`, `render-dx12/src/main.cpp`, `render-dx12/CMakeLists.txt`

**Interfaces:**
- Produces: `StarCatalog::load(path)`; `SkyRenderer::initialize(...)/draw(view, projection, tick, options)`; CLI `--no-sky`, `--no-stars`, `--star-brightness`, `--star-saturation`, `--star-glow`, `--star-parallax`.

- [ ] **Step 1: Failing catalog tests.** Проверить header, 49 454 валидные строки ресурсного CSV, rejected malformed rows, finite direction/distance, absent file fallback.
- [ ] **Step 2: Run catalog test.** Expected: FAIL на отсутствующем `StarCatalog`.
- [ ] **Step 3: Реализовать parser и WIC loader.** CSV загружается один раз; PNG конвертируется в RGBA8; ошибки ресурса выводятся в `render-dx12/build/render-warnings.txt` и не роняют базовую сцену.
- [ ] **Step 4: Добавить sky failing smoke assertion.** `capture_demo.py --require-sky` должен отличаться от clear color и содержать `SKY OK`/`STARS OK` в отчёте.
- [ ] **Step 5: Портировать HLSL.** Full-screen triangle, inverse VP с near z=0/far z=1, rotateY по tick/30, две nebula layers, saturation/brightness. Stars через point list + geometry shader quad, additive blend, depth read без writes.
- [ ] **Step 6: Build и проверки.** Run native tests, `render_smoke.py`, `capture_demo.py`; Expected: HLSL compile PASS, sky/stars visible, прежняя геометрия и управление камерой PASS.
- [ ] **Step 7: Визуально сравнить.** Run `python render-dx12/tests/visual_compare.py`, открыть collage; зафиксировать фактические различия, не требуя одинаковых пикселей.
- [ ] **Step 8: Commit.** `feat(dx12): панорама, небулы и каталог звёзд`.

### Task 4: Native overlay и режимы локаций

**Files:**
- Create: `render-dx12/src/dx/OverlayRenderer.h/.cpp`
- Create: `render-dx12/shaders/overlay.hlsl`
- Modify: `render-dx12/src/dx/Renderer.*`, `render-dx12/src/main.cpp`, `render-dx12/CMakeLists.txt`
- Test: `render-dx12/tests/presentation_tests.cpp`, `render-dx12/tests/capture_locations.py`

**Interfaces:**
- Consumes: модели Tasks 1–2.
- Produces: `OverlayRenderer::draw(location, combat, interaction, camera, width, height)`; layout с clickable rects; D3D12 full-screen pre-multiplied BGRA texture.

- [ ] **Step 1: Failing layout/text tests.** Проверить breakpoint summary 720, body/choices clipping, scroll max, choice hit testing, UTF-8 Russian strings, PLANET ×4 radius и FACILITY clear color.
- [ ] **Step 2: Реализовать Direct2D/DirectWrite/WIC overlay.** Создать factories один раз, рисовать только изменившийся bitmap при необходимости; загружать в D3D12 через aligned upload rows; рендерить после 3D с alpha blend и без depth write.
- [ ] **Step 3: Подключить location presentation.** HP `КОРПУС`, `ЦЕЛЬ`, ход/фаза/тики, facility pips, landing progress и заголовки; SPACE/PLANET/FACILITY вызывают те же модели, что OpenGL.
- [ ] **Step 4: Добавить synthetic location scenes.** `--demo-scene planet` и `--demo-scene facility` показывают facilities без моста; capture script проверяет непустые overlays и resize/DPI.
- [ ] **Step 5: Build/test/view.** Expected: native + location captures PASS, русский текст просмотрен на PNG.
- [ ] **Step 6: Commit.** `feat(dx12): overlays и режимы локаций`.

### Task 5: Бой, выстрелы и разрушения

**Files:**
- Modify: `render-dx12/src/dx/OverlayRenderer.*`, `render-dx12/src/main.cpp`
- Create: `render-dx12/tests/capture_combat.py`, `render-dx12/tests/live_combat.py`
- Modify: `render-dx12/tests/presentation_tests.cpp`

**Interfaces:**
- Consumes: `CombatModel`, timelines, `GameInput` из Task 2.

- [ ] **Step 1: Failing combat presentation/capture.** Синтетическая сцена с armed slots, in/out range target, two beams и destruction должна дать HP/turn/pips/markers/rings; timeline test повторяет 8-tick beam и 600-ms destruction.
- [ ] **Step 2: Реализовать GPU overlay primitives.** Проецировать world positions текущей RH camera; рисовать линии, rings, HP bars, slot digits, selected target, fading beam и expanding destruction ring.
- [ ] **Step 3: Подключить полный боевой ввод.** Цифры, A, X, Esc, Space и picker; отправлять command batch в порядке START_COMBAT → SET_WEAPON_TARGET; ACK title сохраняется.
- [ ] **Step 4: Проверить synthetic captures и native tests.** Expected: все элементы видимы и клики hit-test PASS.
- [ ] **Step 5: Живой combat stand.** Запустить мост с `oncraft.render.combatStand=true`, назначить цель, начать ход; Expected: ACCEPTED, shots/HP по snapshot. Если текущее оружие не пробивает цель, не менять баланс и не заявлять разрушение.
- [ ] **Step 6: Commit.** `feat(dx12): боевой HUD, залпы и разрушения`.

### Task 6: Диалоги, задания и полный ввод локаций

**Files:**
- Modify: `render-dx12/src/dx/OverlayRenderer.*`, `render-dx12/src/main.cpp`, `render-dx12/src/input/GameInput.*`
- Create: `render-dx12/tests/capture_interactions.py`, `render-dx12/tests/live_interactions.py`
- Modify: `render-dx12/tests/presentation_tests.cpp`

**Interfaces:**
- Consumes: полный interaction DTO, `InteractionModel`, ACK gate и location commands.

- [ ] **Step 1: Failing interaction tests.** Проверить J/Tab/Esc, Enter/1..9, arrows, PageUp/PageDown/Home/End, wheel regions, accept/turn-in pseudo choices, disable повторной команды до ACK, DARK/LIGHT F2.
- [ ] **Step 2: Реализовать модальные экраны.** Заголовок/subtitle/status, body, summary, choices, activity prev/next, scrollbars и clipping; русский DirectWrite text layout.
- [ ] **Step 3: Подключить ввод до игрового.** Modal потребляет mouse/key/scroll первым; затем L/T/1..9/Esc локаций; автопилот и camera работают только при неиспользованном событии.
- [ ] **Step 4: Synthetic captures.** Проверить длинный русский dialogue, несколько activities, disabled choice, scrolling и обе темы на 1280×720 и узком окне.
- [ ] **Step 5: Живой проход.** Start near earth → L/90 ticks → facility 1 → J → choice → Tab → accept/turn-in если доступно → Esc/T. Expected: команды ACCEPTED и состояние snapshot меняется; отсутствующий доступный quest не считается ошибкой клиента.
- [ ] **Step 6: Commit.** `feat(dx12): диалоги, задания и навигация`.

### Task 7: XAudio2 и финальная приёмка

**Files:**
- Create: `render-dx12/src/audio/AudioEngine.h/.cpp`, `render-dx12/tests/audio_tests.cpp`
- Modify: `render-dx12/src/main.cpp`, `render-dx12/CMakeLists.txt`, `render-dx12/README.md`, `render-dx12/NOTES.md`, `docs/render-acceptance.md`

**Interfaces:**
- Produces: `AudioEngine::initialize/update(snapshot)/sampleCombat(now)/shutdown`; CLI `--no-audio`; voice diagnostics в smoke report.

- [ ] **Step 1: Failing WAV/timeline tests.** PCM16 stereo/mono decode, unsupported format error, engine loop player+≤7 nearest NPC, stop outside SPACE, module break only on new transition, laser/hit/explosion один раз.
- [ ] **Step 2: Реализовать XAudio2.** Загрузить пять существующих WAV один раз, ограничить voices, обновлять 3D positions/listener; `--no-audio` и отсутствие устройства безопасно отключают звук.
- [ ] **Step 3: Build и полный regression.** Run все native executables, `render_smoke.py`, `capture_demo.py`, location/combat/interaction captures, `live_commands.py`, `live_probe.py`, `live_combat.py`, `live_interactions.py`, `visual_compare.py`; Expected: все автоматические проверки PASS.
- [ ] **Step 4: Просмотреть свежие снимки.** Проверить sky, bodies/ships, combat, planet/facility, dialogue/activity и light theme; записать только наблюдаемый результат.
- [ ] **Step 5: Обновить документацию.** Убрать перенесённые ограничения, описать все CLI/клавиши, single-client, audio fallback, свежие avg/p95 и EXE size.
- [ ] **Step 6: Commit.** `feat(dx12): аудио и завершение OpenGL-переноса`.
- [ ] **Step 7: Запустить результат.** Открыть мост и DX12, проверить responding window и оставить оба пользователю.
