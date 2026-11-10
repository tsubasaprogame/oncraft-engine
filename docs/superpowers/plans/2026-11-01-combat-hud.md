# Combat HUD Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Показать во внешнем боевом рендере только HP корпусов, ход и фазу, а также однократное визуальное разрушение корабля без изменения ядра и протокола.

**Architecture:** `CombatPresentation` формирует чистую HUD-модель из существующего `RenderSnapshot`. `CombatDestructionTimeline` отдельно отслеживает переход HP к нулю. `CombatGlOverlay` только рисует эти модели, включая текст через существующий `StbFontAtlas`; весь GL остаётся в render-потоке.

**Tech Stack:** Kotlin, JUnit 5, kotlin.test, LWJGL 3 / OpenGL 3.3, STB TrueType, Gradle.

## Global Constraints

- Не изменять Activity, доменные слои, `:render-api` и `:render-bridge`.
- Не показывать щит, legacy `shieldHp` или полосу редукции входящего урона.
- Не менять боевой баланс, скорость, спавн и механику редукции урона.
- Не снижать пороги JaCoCo: LINE ≥ 80%, BRANCH ≥ 75%.
- Перед каждым производственным изменением сначала получить ожидаемый failing-test.
- Не оставлять Java/Gradle-процессы после живой приёмки; сохранения восстановить из резервной копии.

---

### Task 1: Чистая hull-only HUD-модель

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatPresentation.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatPresentationTest.kt`

**Interfaces:**
- Consumes: существующие `RenderSnapshot`, `RenderCombat`, `RenderShip`.
- Produces:
  - `CombatHullPanelPresentation(shipId: String, currentHp: Int, maxHp: Int, text: String)`
  - `CombatHudPresentation(player: CombatHullPanelPresentation?, target: CombatHullPanelPresentation?, turnText: String?, phaseText: String?, remainingTicks: Int?)`
  - `CombatPresentation.hud: CombatHudPresentation`
  - `CombatPresentation.destructions: List<ActiveDestruction>` добавляется в Task 2.

- [ ] **Step 1: Заменить legacy-тест защиты failing-тестами HUD**

Удалить тест `protection presentation uses shield reduction rather than legacy shield hp` и добавить:

```kotlin
@Test
fun `hud exposes exact hull values for player and selected target only`() {
    val player = ship("player", player = true, hullHp = 73, maxHullHp = 200, shieldHp = 999)
    val npc = ship("npc", hullHp = 40, maxHullHp = 100, shieldReductionPercent = 35)
    val model = CombatPresentation(
        snapshot(listOf(player, npc), combat(sharedTargetId = "npc")),
    )

    assertEquals("73 / 200", model.hud.player?.text)
    assertEquals("40 / 100", model.hud.target?.text)
    assertEquals("ХОД 1", model.hud.turnText)
    assertEquals("РАЗРЕШЕНИЕ", model.hud.phaseText)
    assertEquals(90, model.hud.remainingTicks)
}

@Test
fun `hud hides missing panels and clamps countdown`() {
    val noPlayer = CombatPresentation(snapshot(listOf(ship("npc"))))
    val resolving = CombatPresentation(
        snapshot(
            listOf(ship("player", player = true)),
            combat().copy(tickRemaining = -4),
        ),
    )

    assertNull(noPlayer.hud.player)
    assertNull(noPlayer.hud.target)
    assertNull(noPlayer.hud.turnText)
    assertNull(noPlayer.hud.phaseText)
    assertNull(noPlayer.hud.remainingTicks)
    assertEquals(0, resolving.hud.remainingTicks)
}
```

- [ ] **Step 2: Запустить тесты и подтвердить RED**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.CombatPresentationTest --console=plain
```

Expected: компиляция падает, потому что `CombatPresentation.hud` ещё не существует.

- [ ] **Step 3: Добавить минимальную модель**

В `CombatPresentation.kt` удалить `shieldReductionPercent` из `CombatShipPresentation` и добавить:

```kotlin
data class CombatHullPanelPresentation(
    val shipId: String,
    val currentHp: Int,
    val maxHp: Int,
) {
    val text: String get() = "$currentHp / $maxHp"
}

data class CombatHudPresentation(
    val player: CombatHullPanelPresentation?,
    val target: CombatHullPanelPresentation?,
    val turnText: String?,
    val phaseText: String?,
    val remainingTicks: Int?,
)
```

В `CombatPresentation` добавить `val hud: CombatHudPresentation`, а в конце `init` вычислить:

```kotlin
fun panel(ship: org.oncraft.render.api.RenderShip?) = ship?.let {
    CombatHullPanelPresentation(it.id, it.hullHp, it.maxHullHp)
}
val selectedTargetId = snapshot.combat?.sharedTargetId
    ?: slots.firstOrNull { it.targetId != null }?.targetId
hud = CombatHudPresentation(
    player = panel(player),
    target = panel(selectedTargetId?.let(shipsById::get)),
    turnText = snapshot.combat?.let { "ХОД ${it.turnNumber}" },
    phaseText = snapshot.combat?.let {
        if (snapshot.worldPhase == org.oncraft.render.api.RenderWorldPhase.RESOLVING) {
            "РАЗРЕШЕНИЕ"
        } else {
            "ПЛАНИРОВАНИЕ"
        }
    },
    remainingTicks = snapshot.combat
        ?.takeIf { snapshot.worldPhase == org.oncraft.render.api.RenderWorldPhase.RESOLVING }
        ?.tickRemaining
        ?.coerceAtLeast(0),
)
```

Убрать присваивание удалённого поля из `CombatShipPresentation`; `hpFraction` и остальная логика не меняются.

- [ ] **Step 4: Повторить тесты и подтвердить GREEN**

Run: команду из Step 2.
Expected: `BUILD SUCCESSFUL`, все `CombatPresentationTest` проходят.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatPresentation.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatPresentationTest.kt
git commit -m "feat: model hull-only combat HUD"
```

---

### Task 2: Детерминированный timeline разрушения

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatDestructionTimeline.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatDestructionTimelineTest.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatPresentation.kt`

**Interfaces:**
- Consumes: `RenderSnapshot`, `RenderLocationKind`, `RenderPoint`.
- Produces:
  - `ActiveDestruction(shipId: String, position: RenderPoint, progress: Float)`
  - `CombatDestructionTimeline.offer(snapshot: RenderSnapshot, nowNanos: Long)`
  - `CombatDestructionTimeline.sample(nowNanos: Long): List<ActiveDestruction>`
  - `CombatPresentation(snapshot, armedSlots, activeShots, destructions)`; новый параметр имеет default `emptyList()`.

- [ ] **Step 1: Написать failing-тесты**

Создать тест с компактными фабриками `snapshot()` и `ship()` по образцу `CombatPresentationTest`:

```kotlin
class CombatDestructionTimelineTest {
    @Test
    fun `hull transition creates one bounded effect at authoritative position`() {
        val timeline = CombatDestructionTimeline()
        timeline.offer(snapshot(sequence = 1, hullHp = 20), 0)
        timeline.offer(snapshot(sequence = 2, hullHp = 0, x = 30f, y = 40f), 100)
        timeline.offer(snapshot(sequence = 3, hullHp = 0, x = 30f, y = 40f), 200)

        val active = timeline.sample(300).single()
        assertEquals("npc", active.shipId)
        assertEquals(RenderPoint(30f, 40f), active.position)
        assertEquals(300f / 600_000_000f, active.progress)
        assertTrue(timeline.sample(600_000_001L).isEmpty())
    }

    @Test
    fun `initially dead ship and old snapshots do not create effects`() {
        val timeline = CombatDestructionTimeline()
        timeline.offer(snapshot(sequence = 2, hullHp = 0), 0)
        timeline.offer(snapshot(sequence = 1, hullHp = 20), 100)
        assertTrue(timeline.sample(200).isEmpty())
    }

    @Test
    fun `system change and leaving space clear effects`() {
        val timeline = CombatDestructionTimeline()
        timeline.offer(snapshot(sequence = 1, hullHp = 20), 0)
        timeline.offer(snapshot(sequence = 2, hullHp = 0), 100)
        assertEquals(1, timeline.sample(200).size)
        timeline.offer(snapshot(sequence = 3, systemId = "other", hullHp = 0), 300)
        assertTrue(timeline.sample(400).isEmpty())
        timeline.offer(snapshot(sequence = 4, hullHp = 20), 500)
        timeline.offer(snapshot(sequence = 5, hullHp = 0, location = RenderLocationKind.PLANET), 600)
        assertTrue(timeline.sample(700).isEmpty())
    }
}
```

Фабрики должны позволять задавать `sequence`, `systemId="sol"`, `hullHp`, `x=0f`, `y=0f`, `location=RenderLocationKind.SPACE`; корабль имеет `id="npc"`, `maxHullHp=100`.

- [ ] **Step 2: Запустить и подтвердить RED**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.CombatDestructionTimelineTest --console=plain
```

Expected: `Unresolved reference: CombatDestructionTimeline`.

- [ ] **Step 3: Реализовать timeline**

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderSnapshot

data class ActiveDestruction(
    val shipId: String,
    val position: RenderPoint,
    val progress: Float,
)

class CombatDestructionTimeline {
    private data class Event(val shipId: String, val position: RenderPoint, val startedAt: Long)
    private var current: RenderSnapshot? = null
    private var events = emptyMap<String, Event>()

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        if (snapshot.location.kind != RenderLocationKind.SPACE) {
            current = null
            events = emptyMap()
            return
        }
        if (old?.systemId != snapshot.systemId) events = emptyMap()
        if (old?.systemId == snapshot.systemId) {
            val previousHull = old.ships.associate { it.id to it.hullHp }
            snapshot.ships.forEach { ship ->
                if (previousHull[ship.id]?.let { it > 0 } == true && ship.hullHp <= 0 && ship.id !in events) {
                    events += ship.id to Event(ship.id, ship.position, nowNanos)
                }
            }
        }
        current = snapshot
    }

    fun sample(nowNanos: Long): List<ActiveDestruction> = events.values.mapNotNull { event ->
        val progress = ((nowNanos - event.startedAt).toFloat() / DURATION_NANOS).coerceIn(0f, 1f)
        if (nowNanos - event.startedAt > DURATION_NANOS) null else ActiveDestruction(
            event.shipId,
            event.position,
            progress,
        )
    }.sortedBy { it.shipId }

    private companion object { const val DURATION_NANOS = 600_000_000L }
}
```

- [ ] **Step 4: Подключить чистую модель эффектов и подтвердить GREEN**

Добавить в `CombatPresentation` параметр `destructions: List<ActiveDestruction> = emptyList()` и одноимённое `val`. Повторить команду Step 2, затем также `CombatPresentationTest`.
Expected: оба тестовых класса проходят.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatDestructionTimeline.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatPresentation.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatDestructionTimelineTest.kt
git commit -m "feat: track combat destruction for rendering"
```

---

### Task 3: OpenGL HUD и кольцо разрушения

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatGlOverlay.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`

**Interfaces:**
- Consumes: `CombatPresentation.hud`, `CombatPresentation.destructions`, `StbFontAtlas`, `TextLayout`, существующие `render/text.vert` и `render/text.frag`.
- Produces: текстовые HP/ход/фаза/countdown и одно expanding/fading ring на каждое `ActiveDestruction`; публичный протокол не меняется.

- [ ] **Step 1: Зафиксировать failing-интеграционный тест компиляции**

В `LwjglMain.kt` сначала добавить использование ещё отсутствующего результата `destructionTimeline.sample(now)` в вызов `CombatPresentation`:

```kotlin
val destructionTimeline = CombatDestructionTimeline()
// Внутри consumeLatestSnapshot после combatAudioTimeline.offer(it, now):
destructionTimeline.offer(it, now)
// В combatPresentationForLocation добавить четвёртый аргумент:
destructionTimeline.sample(now)
```

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:compileKotlin --console=plain
```

Expected до подключения параметра: несоответствие аргументов `combatPresentationForLocation`. Если Task 2 уже дал default-параметр, компиляция успешна и служит baseline; failing-поведение этого GL-only шага проверяется живой приёмкой, а не искусственным падением.

- [ ] **Step 2: Расширить `combatPresentationForLocation`**

Найти функцию в начале `LwjglMain.kt` и принять четвёртый аргумент:

```kotlin
internal fun combatPresentationForLocation(
    snapshot: org.oncraft.render.api.RenderSnapshot,
    armedSlots: Set<Int>,
    activeShots: List<ActiveVolleyShot>,
    destructions: List<ActiveDestruction>,
) = if (snapshot.location.kind == org.oncraft.render.api.RenderLocationKind.SPACE) {
    CombatPresentation(snapshot, armedSlots, activeShots, destructions)
} else {
    null
}
```

Повторить `compileKotlin`. Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 3: Убрать полосу защиты и добавить кольца**

В `drawShipStatus` оставить только фон и HP:

```kotlin
private fun drawShipStatus(batch: VertexBatch, ship: CombatShipPresentation, screen: Vector2f) {
    val x = screen.x - 28f
    val y = screen.y - 43f
    rect(batch, x, y, 56f, 6f, STATUS_BACKGROUND)
    rect(batch, x + 1f, y + 1f, 54f * ship.hpFraction, 4f, HP_COLOR)
}
```

После `model.beams.forEach` добавить:

```kotlin
model.destructions.forEach { destruction ->
    project(destruction.position, camera, target, width, height)?.let { screen ->
        screenCircle(
            batch,
            screen.x,
            screen.y,
            25f + destruction.progress * 65f,
            CombatPresentationColor.SELECTED.rgba.copy(alpha = 1f - destruction.progress),
        )
    }
}
```

- [ ] **Step 4: Добавить текст через существующий атлас**

В `CombatGlOverlay` инициализировать второй shader program `render/text.vert` + `render/text.frag`, отдельные VAO/VBO с stride 8 (`x,y,u,v,r,g,b,a`), `GL_R8` texture из `StbFontAtlas.load("/fonts/Canada1500-Regular.ttf")` и `TextLayout`. Переиспользовать существующие `createProgram`, `compileShader`, `resourceText`; освобождать atlas, texture, VAO/VBO, program и FloatBuffer в `close()`.

Добавить приватные методы с точными сигнатурами:

```kotlin
private fun drawHud(model: CombatHudPresentation, width: Int, height: Int)
private fun drawHudText(text: String, x: Float, y: Float, size: Float, width: Int, height: Int)
private fun flushText(width: Int, height: Int)
private fun textVertex(x: Float, y: Float, u: Float, v: Float, color: CombatRgba)
```

`drawHud` вызывается после panel batch и перед восстановлением `GL_DEPTH_TEST` и рисует:

```kotlin
model.player?.let { drawHudText("КОРПУС  ${it.text}", 16f, 16f, 18f, width, height) }
model.target?.let {
    val text = "ЦЕЛЬ  ${it.text}"
    drawHudText(text, width - 260f, 16f, 18f, width, height)
}
model.turnText?.let { drawHudText(it, width / 2f - 48f, 16f, 18f, width, height) }
model.phaseText?.let { drawHudText(it, width / 2f - 90f, 40f, 15f, width, height) }
model.remainingTicks?.let { drawHudText("ТИКИ  $it", width / 2f - 42f, 62f, 14f, width, height) }
```

`drawHudText` раскладывает строку через `TextLayout.layout(text, Float.MAX_VALUE, font, size)`, создаёт шесть вершин на bitmap-глиф по UV атласа и вызывает `flushText`. `flushText` использует `uViewport`, `uContentScale=(1,1)`, `uAtlas=0`, dynamic VBO и `GL_TRIANGLES`; scissor не нужен.

- [ ] **Step 5: Компиляция и полные автоматические проверки**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:check --console=plain
```

Expected: `BUILD SUCCESSFUL`, пороги покрытия пройдены. GL-only `CombatGlOverlay` остаётся в существующем списке исключений JaCoCo; список не расширять.

- [ ] **Step 6: Commit**

```bash
git add render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatGlOverlay.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt
git commit -m "feat: render combat hull and destruction HUD"
```

---

### Task 4: Живой бой до разрушения и документация

**Files:**
- Modify: `docs/render-acceptance.md`

**Interfaces:**
- Consumes: задокументированный `-Doncraft.render.startNear=earth -Doncraft.render.combatStand=true`.
- Produces: фактические результаты боевой приёмки, без утверждения прослушивания звука инструментом.

- [ ] **Step 1: Сделать резервную копию и запустить стенд**

Скопировать `saves/player.json`, `saves/autosave.json`, `saves/autosave.json.bak` в новый каталог под ignored `build/manual-acceptance/`. Запустить два видимых процесса:

```bash
./gradlew :render-bridge:run -Doncraft.render.port=4748 -Doncraft.render.startNear=earth -Doncraft.render.combatStand=true --console=plain
./gradlew :render-lwjgl:run -Doncraft.render.port=4748 --console=plain
```

Не включать benchmark и `shipCount`. Дождаться `127.0.0.1:4748 LISTENING` и окна `SPACE`.

- [ ] **Step 2: Провести бой**

Нажать `A`, кликнуть ЛКМ по ближайшему NPC, нажимать `Space` после завершения каждого разрешения. Зафиксировать снимками:

- точные HP игрока и цели;
- уменьшение HP цели после попаданий;
- `ХОД N`, `ПЛАНИРОВАНИЕ` / `РАЗРЕШЕНИЕ` и countdown;
- отсутствие второй полосы защиты;
- одно кольцо разрушения при переходе HP цели к нулю, без повторения на следующих кадрах.

Проверить client log на отсутствие `OpenAL: command failed`. Не писать, что звук услышан: инструмент подтверждает только события и отсутствие ошибок.

- [ ] **Step 3: Остановить процессы и восстановить сохранения**

Закрыть окно клиента. Остановить только записанный PID моста, проверить `jps -l` и отсутствие `LISTENING` на `4748`. Вернуть три файла сохранений из резервной копии.

- [ ] **Step 4: Обновить документацию и повторить проверку**

В `docs/render-acceptance.md` добавить фактически наблюдавшиеся пункты и команды. Затем:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:check --console=plain
git diff --check
git status --short
```

Expected: `BUILD SUCCESSFUL`; в status отсутствуют Activity-файлы и случайные результаты запуска; чужие `.agents/skills/token-efficient-gamedev/` и `.skill-work/` не добавляются.

- [ ] **Step 5: Commit**

```bash
git add docs/render-acceptance.md
git commit -m "docs: record combat HUD destruction acceptance"
```
