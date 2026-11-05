# Shield HUD Legacy Removal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Удалить из Compose UI представление щита как HP и связанные ложные эффекты, сохранив процентную редукцию, броню, отдельные повреждения модулей и save v1.

**Architecture:** Изменения ограничены `:ui-desktop`: текстовые представления получают `shieldReduction` из существующего `ShipInstance.stats`, а боевой feedback вычисляется только по изменению `hullHp`. Для правил звука и всплывающего урона создаётся маленькая чистая функция `resolveCombatHitFeedback`; доменный `DamagePipeline`, сериализация и render contract не меняются.

**Tech Stack:** Kotlin, Compose Desktop, JUnit 5, kotlin.test, Gradle, существующие headless Compose UI-тесты.

## Global Constraints

- Работать только в `oncraft-master-consolidate`; другие копии проекта не изменять.
- Не менять `DamagePipeline`, процентную редукцию щита, броню корпуса, броню и отдельные повреждения модулей.
- Не менять `ShipInstance.shieldHp`, `maxShieldHp`, JSON, render API и `SaveMigrator`; новая миграция и новая версия save не нужны.
- Не менять отдельный параметр `damageReduction`, используемый сканированием.
- Не затрагивать шесть файлов с уже сделанными, но не закоммиченными изменениями автопилота.
- Не выполнять commit или push без отдельной просьбы владельца.
- Для каждого изменения сначала запустить failing-тест, затем минимальную реализацию и passing-тест.

---

### Task 1: Процент щита на экране корабля

**Files:**
- Modify: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/ShipScreenTestHost.kt:53-68`
- Create: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/ShipScreenShieldUiTest.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/ShipScreen.kt:386-394`

**Interfaces:**
- Consumes: `ShipInstance.stats["shieldReduction"]: Int?`; отсутствие ключа означает `0 %`.
- Produces: на `ShipScreen` отдельные значения `Корпус = hullHp / maxHullHp`, `Щит = N %`; `shieldHp` в UI не используется.

- [ ] **Step 1: Добавить характеристики в тестовый корабль и failing UI-тест**

В `ShipScreenTestHost.kt` добавить `stats` в существующий конструктор `ShipInstance`:

```kotlin
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        stats = mapOf("shieldReduction" to 35, "hullArmor" to 2),
        slots = listOf(
```

Создать `ShipScreenShieldUiTest.kt`:

```kotlin
package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class ShipScreenShieldUiTest {

    @Test
    fun `shield is shown as percent rather than hit points`() = uiTest {
        setContent { ShipScreenTestHost() }

        onNodeWithText("Щит").assertExists()
        onNodeWithText("35 %").assertExists()
        onNodeWithText("100 / 100").assertDoesNotExist()
        onNodeWithText("200 / 200").assertExists()
    }
}
```

- [ ] **Step 2: Запустить тест и убедиться, что он падает на старом тексте**

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.uitest.ShipScreenShieldUiTest" --console=plain
```

Expected: FAIL; узел `35 %` отсутствует, потому что экран показывает `100 / 100`.

- [ ] **Step 3: Заменить одну строку представления**

В `ShipScreen.kt` заменить shield-HP на существующий stat:

```kotlin
                StatRow("Корпус", "${ship.hullHp} / ${ship.maxHullHp}")
                StatRow("Щит", "${ship.stats["shieldReduction"] ?: 0} %")
                StatRow("Топливо", "${ship.fuel} / ${ship.maxFuel}")
```

Броню не добавлять в эту строку и не вычитать из процента.

- [ ] **Step 4: Повторить узкий тест**

```bash
./gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.uitest.ShipScreenShieldUiTest" --console=plain
```

Expected: PASS, `BUILD SUCCESSFUL`.

---

### Task 2: Процент щита в боевом оверлее и hover-подсказке

**Files:**
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/systemmap/CombatOverlay.kt:19-103`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/systemmap/HoverTooltip.kt:73-93`
- Create: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/systemmap/ShipProtectionPresentationTest.kt`

**Interfaces:**
- Consumes: `ShipInstance`, включая `hullHp`, `maxHullHp`, `stats` и `name`.
- Produces: `internal fun buildCombatTargetStatus(ship: ShipInstance): String`.
- Produces: `internal fun buildShipTooltipText(ship: ShipInstance, faction: String?, dist: Int): String`.
- Обе функции форматируют щит как `N%`; расчёт редукции остаётся в доменных stats.

- [ ] **Step 1: Написать failing-тесты точного текста**

Создать `ShipProtectionPresentationTest.kt`:

```kotlin
package org.oncraft.ui.desktop.systemmap

import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals

class ShipProtectionPresentationTest {

    private val ship = ShipInstance(
        id = "enemy",
        templateId = "scout",
        name = "Scout",
        hullHp = 80,
        maxHullHp = 100,
        shieldHp = 50,
        maxShieldHp = 50,
        stats = mapOf("shieldReduction" to 25, "hullArmor" to 2, "armor" to 1),
    )

    @Test
    fun `combat target status contains hull and shield reduction only`() {
        assertEquals(
            "Hull 80/100  Shield 25%",
            buildCombatTargetStatus(ship),
        )
    }

    @Test
    fun `ship tooltip contains percent and keeps separate faction and distance`() {
        assertEquals(
            "Scout\nHull: 80/100\nShield: 25%\nDist: 42\nFaction: PIRATES",
            buildShipTooltipText(ship, faction = "PIRATES", dist = 42),
        )
    }

    @Test
    fun `missing shield reduction is shown as zero percent`() {
        val unshielded = ship.copy(stats = mapOf("hullArmor" to 2))

        assertEquals("Hull 80/100  Shield 0%", buildCombatTargetStatus(unshielded))
    }
}
```

- [ ] **Step 2: Запустить тесты и убедиться в ожидаемом сбое**

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.systemmap.ShipProtectionPresentationTest" --console=plain
```

Expected: compilation FAIL с `unresolved reference` для `buildCombatTargetStatus` и `buildShipTooltipText`.

- [ ] **Step 3: Добавить чистые форматтеры и подключить их к Compose**

В `CombatOverlay.kt` добавить импорт и функцию:

```kotlin
import org.oncraft.ship.model.ShipInstance
```

```kotlin
internal fun buildCombatTargetStatus(ship: ShipInstance): String =
    "Hull ${ship.hullHp}/${ship.maxHullHp}  Shield ${ship.stats["shieldReduction"] ?: 0}%"
```

Вызов `Text` заменить на:

```kotlin
                    Text(
                        text = buildCombatTargetStatus(targetShip.ship),
                        color = Color(0xFFFFCC80),
                        fontSize = 11.sp
                    )
```

В KDoc оверлея заменить `hull/shield` на `hull/shield reduction`.

В `HoverTooltip.kt` добавить импорт:

```kotlin
import org.oncraft.ship.model.ShipInstance
```

Заменить возвращаемый `buildString` в `buildShipTooltip` делегированием:

```kotlin
    return buildShipTooltipText(ship, sh.faction, dist)
}
```

Добавить функцию в том же файле:

```kotlin
internal fun buildShipTooltipText(
    ship: ShipInstance,
    faction: String?,
    dist: Int,
): String = buildString {
    append("${ship.name}\n")
    append("Hull: ${ship.hullHp}/${ship.maxHullHp}\n")
    append("Shield: ${ship.stats["shieldReduction"] ?: 0}%\n")
    append("Dist: $dist\n")
    append("Faction: $faction")
}
```

- [ ] **Step 4: Повторить тесты представления**

```bash
./gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.systemmap.ShipProtectionPresentationTest" --console=plain
```

Expected: три теста PASS, `BUILD SUCCESSFUL`.

---

### Task 3: Боевые эффекты только по фактическому урону корпуса

**Files:**
- Create: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/combat/CombatHitFeedback.kt`
- Create: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/combat/CombatHitFeedbackTest.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt:768-828`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/world/SystemViewState.kt:88-115`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/SystemMapView.kt:134-160,1369-1400,1594-1643`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/system/SystemScreenHost.kt:337-341`

**Interfaces:**
- Consumes: предыдущий и текущий `hullHp` выбранной цели; `shieldHp` в контракт не передаётся.
- Produces: `internal enum class CombatHitSound { HIT, EXPLOSION }`.
- Produces: `internal data class CombatHitFeedback(val hullDamage: Int, val sound: CombatHitSound?)`.
- Produces: `internal fun resolveCombatHitFeedback(previousHullHp: Int?, currentHullHp: Int?): CombatHitFeedback`.
- `SystemViewState.combatTargetHp` становится `Int?`; `damagePopupIsShield` удаляется.

- [ ] **Step 1: Написать failing-тесты правил feedback**

Создать `CombatHitFeedbackTest.kt`:

```kotlin
package org.oncraft.ui.desktop.combat

import kotlin.test.Test
import kotlin.test.assertEquals

class CombatHitFeedbackTest {

    @Test
    fun `hull loss produces hit sound and actual hull damage`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 8, sound = CombatHitSound.HIT),
            resolveCombatHitFeedback(previousHullHp = 80, currentHullHp = 72),
        )
    }

    @Test
    fun `lethal hull loss produces explosion`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 80, sound = CombatHitSound.EXPLOSION),
            resolveCombatHitFeedback(previousHullHp = 80, currentHullHp = 0),
        )
    }

    @Test
    fun `unchanged hull produces no popup or sound`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 0, sound = null),
            resolveCombatHitFeedback(previousHullHp = 80, currentHullHp = 80),
        )
    }

    @Test
    fun `missing baseline produces no false hit`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 0, sound = null),
            resolveCombatHitFeedback(previousHullHp = null, currentHullHp = 80),
        )
    }

    @Test
    fun `repair or missing target never becomes damage`() {
        assertEquals(0, resolveCombatHitFeedback(70, 80).hullDamage)
        assertEquals(0, resolveCombatHitFeedback(70, null).hullDamage)
    }
}
```

- [ ] **Step 2: Запустить тест и убедиться, что нового API ещё нет**

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.combat.CombatHitFeedbackTest" --console=plain
```

Expected: compilation FAIL с `unresolved reference` для feedback-типов и функции.

- [ ] **Step 3: Реализовать чистую функцию**

Создать `CombatHitFeedback.kt`:

```kotlin
package org.oncraft.ui.desktop.combat

internal enum class CombatHitSound { HIT, EXPLOSION }

internal data class CombatHitFeedback(
    val hullDamage: Int,
    val sound: CombatHitSound?,
)

internal fun resolveCombatHitFeedback(
    previousHullHp: Int?,
    currentHullHp: Int?,
): CombatHitFeedback {
    val hullDamage = if (previousHullHp == null || currentHullHp == null) {
        0
    } else {
        (previousHullHp - currentHullHp).coerceAtLeast(0)
    }
    val sound = when {
        hullDamage == 0 || currentHullHp == null -> null
        currentHullHp <= 0 -> CombatHitSound.EXPLOSION
        else -> CombatHitSound.HIT
    }
    return CombatHitFeedback(hullDamage, sound)
}
```

- [ ] **Step 4: Подключить feedback в Main и убрать shield-HP из состояния**

В `Main.kt` добавить:

```kotlin
import org.oncraft.ui.desktop.combat.CombatHitSound
import org.oncraft.ui.desktop.combat.resolveCombatHitFeedback
```

Внутри блока `if (shots != worldState.combatShots)` сразу после `worldState.combatShots = shots` оставить определение `targetId`, а старый расчёт `newDmg`, `hullLost` и `damagePopupIsShield` заменить на:

```kotlin
                    val targetId = sysSnap.combatState?.plans?.get(sysSnap.playerShipId)?.target
                    val targetShip = targetId?.let { sysSnap.state.findShip(it) }
                    val feedback = resolveCombatHitFeedback(
                        previousHullHp = worldState.combatTargetHp,
                        currentHullHp = targetShip?.ship?.hullHp,
                    )
                    worldState.combatLastDamage = feedback.hullDamage
                    if (feedback.hullDamage > 0) {
                        worldState.damageEventCounter++
                    }
                    when (feedback.sound) {
                        CombatHitSound.EXPLOSION -> AudioEngine.play("audio/combat/explosion.wav")
                        CombatHitSound.HIT -> AudioEngine.play("audio/combat/hit.wav")
                        null -> Unit
                    }
```

Существующий блок проигрывания `laser.wav` оставить без изменений. После него весь старый блок `// c.3.4: звук попадания/взрыва по цели.` заменить только обновлением базовой линии:

```kotlin
                    // Базовая линия следующего снапшота — только HP корпуса.
                    worldState.combatTargetHp = targetShip?.ship?.hullHp
```

В `SystemViewState.kt` удалить свойство `damagePopupIsShield` и заменить HP цели:

```kotlin
    /** Последний фактический урон корпуса цели — для всплывашки. */
    var combatLastDamage: Int by mutableStateOf(0)

    /** Счётчик событий урона: инкремент запускает анимацию всплывашки. */
    var damageEventCounter: Int by mutableStateOf(0)
```

```kotlin
    /** HP корпуса цели в предыдущем снапшоте. null — базовой линии нет. */
    var combatTargetHp: Int? by mutableStateOf(null)
```

- [ ] **Step 5: Убрать цветовую модель «урон щита» из SystemMapView**

Удалить параметр `damagePopupIsShield: Boolean = false` из `SystemMapView` и аргумент `damagePopupIsShield = worldState.damagePopupIsShield` из `SystemScreenHost`.

В блоке вспышки заменить выбор цвета по `shieldHp` на:

```kotlin
                    // Вспышка запускается только фактическим уроном корпуса.
                    val ringColor = Color(0xFFFF5252).copy(alpha = alpha)
```

Во всплывающем уроне заменить выбор `popupColor` на:

```kotlin
                val popupColor = Color(0xFFFF5252)
```

Поскольку `combatLastDamage` теперь равен фактическому `hullDamage`, существующие условия `combatLastDamage > 0` не запускают вспышку или popup при нулевом уроне корпуса.

- [ ] **Step 6: Запустить unit-тесты и весь модуль UI**

```bash
./gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.combat.CombatHitFeedbackTest" --console=plain
./gradlew.bat :ui-desktop:test --console=plain
```

Expected: обе команды PASS, `BUILD SUCCESSFUL`; отсутствуют ошибки компиляции на удалённый `damagePopupIsShield` и старый `Pair<Int, Int>`.

- [ ] **Step 7: Проверить отсутствие легаси-ссылок в production UI**

С помощью Grep по `ui-desktop/src/main` выполнить поиск:

```text
shieldHp|maxShieldHp|shield_down|damagePopupIsShield
```

Expected: совпадений нет. Поля в `ship-model` и других модулях этот поиск не затрагивает.

---

### Task 4: Регрессионная проверка боевой модели и всего проекта

**Files:**
- Test only: `ship-model/src/test/kotlin/org/oncraft/ship/model/DamagePipelineTest.kt`
- Test only: `slices-session/src/test/kotlin/org/oncraft/app/ship/ShipStatsRecomputerTest.kt`
- Inspect: все файлы Tasks 1-3 и `git diff`; production save/domain-файлы не изменять.

**Interfaces:**
- Consumes: реализация Tasks 1-3.
- Produces: подтверждение, что процент щита, броня корпуса, броня модулей и save v1 не изменились.

- [ ] **Step 1: Прогнать существующие тесты боевых формул и пересчёта характеристик**

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew.bat :ship-model:test :slices-session:test --console=plain
```

Expected: PASS. В частности, `DamagePipelineTest` подтверждает порядок щит → сопротивление → броня корпуса → броня модулей и предел 80 %.

- [ ] **Step 2: Запустить полный check**

```bash
./gradlew.bat check --console=plain
```

Expected: `BUILD SUCCESSFUL`; ранее добавленные тесты автопилота также остаются зелёными.

- [ ] **Step 3: Проверить diff и границы сохранений**

```bash
git diff --check
git status --short
git diff --name-only
```

Expected: `git diff --check` без вывода и ошибок. В diff отсутствуют `SaveMigrator`, save JSON, `DamagePipeline.kt`, `ShipInstance.kt`, `CombatEngine.kt` и content-файлы. Присутствуют только UI/тесты этой задачи, новые spec/plan и шесть ранее изменённых файлов автопилота.

- [ ] **Step 4: Зафиксировать результат без коммита**

Сообщить владельцу фактические результаты команд, перечислить изменённые места HUD и отдельно отметить: боевая формула, отдельный урон модулей и save v1 не менялись. Не выполнять commit или push.
