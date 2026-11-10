# Interaction UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Создать удобный SR2-подобный hub-диалог и Activity summary в LWJGL с современной типографикой, клавиатурой/мышью и светлой/тёмной темами.

**Architecture:** Additive render DTO + cached provider/CommandGate; чистые TextLayout/UiPalette/InputController; STB atlas и GL-only overlay. InteractionSession остаётся единственной бизнес-границей.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, Jackson, JUnit 5, LWJGL 3.3.6, STB TrueType, OpenGL 3.3, JOML.

**Spec:** `docs/superpowers/specs/2026-10-31-interaction-ui-design.md`

## Global Constraints

- Нет chat/social/input/minigames/full quest runner/stations/LLM.
- Нет доменных типов в render-api; схема 1; hub IDs берутся сервером, не клиентом.
- Нет optimistic transition: повторный choice только после ACK; rejected choice публикует актуальное состояние.
- `transitionMutex` нереентерабелен; GameLoop callbacks остаются без runBlocking.
- Текст: Unicode code points, `А`, `я`, `Ё`; atlas один раз, native/GL ресурсы закрываются.
- Две отдельные палитры с контрастом WCAG AA; `F2` локально, не команда/реплей.
- TDD RED→GREEN, независимые ревью, явный staging без чужих изменений.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.

## Review Focus

- Conditional choices и duplicate facility entries — Task 1.
- Rejected choice/leave/takeoff не оставляет stale dialogue — Task 2.
- Длинный русский текст, `Ё`, surrogate pairs и отсутствующий glyph — Task 3.
- Scroll/HiDPI и перехват ввода модальным UI — Tasks 3–4.
- GL lifecycle, темы и non-background output — Task 4.

---

### Task 1: Interaction DTO, eligibility и provider

**Files:**
- Modify: `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt`
- Modify: `render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt`
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/InteractionSnapshotProvider.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/interaction/InteractionSession.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/LocationSnapshotProvider.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/SnapshotMapper.kt`
- Tests: `InteractionSnapshotProviderTest.kt`, `InteractionSessionTest.kt`, `SnapshotMapperTest.kt`

**Interfaces:**
- DTO по Spec §6; `InteractionSession.activityEligibility(activityId): ActivityEligibility`.
- `InteractionSnapshotProvider.refresh(sessionId?)`/`current()`; `SnapshotMapper.map(..., interaction)`.

- [ ] **Step 1: Write failing JSON/eligibility/provider tests**

Round-trip Cyrillic/rewards/commands/defaults. Membership: active/current giver, completed nonrepeatable excluded, completed repeatable included. canAccept/canTurnIn совпадают с command-side. Conditional choices: hideIfLocked omitted only while locked, unlocked choices included; остальные enabled через ActivityEngine.isChoiceAvailable.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-api:test :render-bridge:test --tests '*InteractionSnapshotProviderTest' --tests '*SnapshotMapperTest' :slices-session:test --tests '*InteractionSessionTest'`
Expected: FAIL — DTO/eligibility/provider отсутствуют.

- [ ] **Step 3: Implement additive protocol and cached projection**

Использовать существующие Activity/Dialogue/Player APIs. Provider вызывает awaitIdle в game coroutine и возвращает полное состояние, не событие. NPC image=null, Activity imageId только из Step.

- [ ] **Step 4: Run affected tests**

Run: `./gradlew :render-api:test :render-bridge:test --tests '*InteractionSnapshotProviderTest' --tests '*SnapshotMapperTest' :slices-session:test --tests '*InteractionSessionTest'`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-api render-bridge slices-session
git commit -m "feat: project dialogues and activities into snapshots"
```

### Task 2: Interaction commands и жизненный цикл моста

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt`
- Tests: `CommandGateTest.kt`, `BridgeRuntimeTest.kt`

**Interfaces:**
- `START_HUB_DIALOGUE`, `CHOOSE_DIALOGUE`, `CLOSE_DIALOGUE`, `ACCEPT_ACTIVITY`, `CHOOSE_ACTIVITY`, `TURN_IN_ACTIVITY`.
- `CommandGate(interactions: InteractionSession? = null)` сохраняет старые вызовы.

- [ ] **Step 1: Write failing command/runtime tests**

Start/choose/close, accept/choose/turn-in, wrong facility, blank session/choice/target, unavailable handler, duplicate commandId, rejected choice with changed snapshot, leave/takeoff invalidation, reconnect full projection.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-bridge:test --tests '*CommandGateTest' --tests '*BridgeRuntimeTest'`
Expected: FAIL — interaction dispatch отсутствует.

- [ ] **Step 3: Implement validation, dispatch and refresh**

Использовать существующий completed/inFlight путь. `START_HUB_DIALOGUE` разрешает hub только серверу из текущего Facility. Rejected choice с изменённым состоянием публикует snapshot, rejected-only без dirty не публикует. LEAVE/TAKEOFF инвалидирует dialogue.

- [ ] **Step 4: Run all bridge tests**

Run: `./gradlew :render-bridge:test`
Expected: PASS, включая combat/location/reconnect.

- [ ] **Step 5: Commit**

```bash
git add render-bridge
git commit -m "feat: route dialogue and activity commands through the bridge"
```

### Task 3: Текст, палитра, layout и ввод

**Files:**
- Modify: `gradle/libs.versions.toml`
- Modify: `render-lwjgl/build.gradle.kts`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StbFontAtlas.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/TextLayout.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/UiPalette.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InteractionLayout.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InteractionInputController.kt`
- Create: `render-lwjgl/src/main/resources/fonts/Canada1500-Regular.ttf`
- Create: `render-lwjgl/src/main/resources/fonts/Canada1500-Bold.ttf`
- Tests: `TextLayoutTest`, `InteractionLayoutTest`, `InteractionInputControllerTest`, `UiPaletteTest`, `StbFontAtlasTest`

**Interfaces:**
- `StbFontAtlas`: atlas/metrics/native close.
- `TextLayout`: wrap по code points, cache по text/width/font/size/scale.
- `UiPalette` dark/light с color roles.
- `InteractionLayout`: body/summary/choices rect, scroll bounds и HiDPI hit-test.
- `InteractionInputController`: focus/scroll/choice pending/ACK gating.

- [ ] **Step 1: Write failing pure-JVM and native tests**

Русский/English, `Ё`, wrap/newline/long word, surrogate pairs, zero width, missing glyph, cache invalidation. Dark/light contrast. Resize/narrow, Home/End, node/step reset, cursor scale, disabled choice skip, repeat Enter/click до ACK.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests '*TextLayoutTest' --tests '*Interaction*Test' --tests '*UiPaletteTest' --tests '*StbFontAtlasTest'`
Expected: FAIL — классы/font отсутствуют.

- [ ] **Step 3: Add STB and implement pure logic/atlas**

Добавить `lwjgl-stb` + natives. Скачать Canada 1500 Regular/Bold с официальной страницы Typodermic Fonts в resources. Шрифт выпущен под CC0 (public domain); отдельный лицензионный файл не добавлять. Один atlas Basic Latin + Cyrillic + punctuation. Не читать TTF кадром.

- [ ] **Step 4: Run tests and coverage**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:jacocoTestCoverageVerification`
Expected: PASS, `А`, `я`, `Ё` bitmaps и native cleanup.

- [ ] **Step 5: Commit**

```bash
git add gradle/libs.versions.toml render-lwjgl
git commit -m "feat: add themed interaction text and input"
```

### Task 4: SR2-диалог и Activity overlay

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InteractionGlOverlay.kt`
- Create: `render-lwjgl/src/main/resources/render/text.vert`
- Create: `render-lwjgl/src/main/resources/render/text.frag`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`
- Modify: `render-lwjgl/build.gradle.kts`
- Tests: `InteractionGlOverlayTest.kt`

**Interfaces:**
- Consumes: Tasks 1–3 и текущий frame state.
- Produces: `InteractionGlOverlay.draw(model, palette, framebuffer)` с atlas text, panel/choices, cleanup.

- [ ] **Step 1: Add failing GL/presentation acceptance tests**

Dark/light non-background pixels для русского текста, scroll/resize, `А`, `я`, `Ё`, no pixel-perfect. После close texture/program/VAO/VBO удалены.

- [ ] **Step 2: Run GL tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests '*InteractionGlOverlayTest'`
Expected: FAIL — renderer отсутствует.

- [ ] **Step 3: Implement GL overlay and modal input**

Использовать text shader с coverage, existing panel geometry и exact-limit buffers. Рисовать после location overlay, scissor/blend/depth сбрасывать. `J`, `Tab`, `F2`, `Esc`, `↑/↓`, `Enter`, `1…9`, Page/Home/End и mouse choices обрабатываются до world handlers.

- [ ] **Step 4: Run client checks**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:check`
Expected: PASS, no skipped GL tests when GLFW доступен.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl
git commit -m "feat: render SR2 dialogue and activity UI"
```

### Task 5: Сквозная приёмка и финальное ревью

**Files:**
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalInteractionE2ETest.kt`
- Только failing-first исправления.

**Interfaces:**
- Consumes: Tasks 1–4.
- Produces: реальная quest UI петля и quality gate.

- [ ] **Step 1: Add real TCP interaction E2E**

Land → facility → start hub → accept → Activity choice → ready → turn-in +100 один раз → repeat rejected → close/leave/takeoff. Проверить events и актуальную projection после rejected choice/reconnect.

- [ ] **Step 2: Run E2E and full verification**

Run: `./gradlew :render-bridge:test --tests '*ExternalInteractionE2ETest'`
Expected: PASS.
Run: `./gradlew test :render-api:check :render-bridge:check :render-lwjgl:check --rerun-tasks --console=plain`
Expected: BUILD SUCCESSFUL, 0 failures.

- [ ] **Step 3: Live visual acceptance and cleanup**

Проверить dark/light, длинный русский текст, scroll, keyboard/mouse choices, отсутствие перехвата миром. Закрыть bridge/client по конкретным PID и проверить порт/jps.

- [ ] **Step 4: Fresh whole-slice review and one fix wave**

Проверить Spec §§2–8 и все production diffs. Critical/Important исправить RED→GREEN; Minor отдельно.

- [ ] **Step 5: Commit E2E and final fixes**

```bash
git add render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalInteractionE2ETest.kt
git commit -m "test: verify dialogue and activity flow end to end"
```
