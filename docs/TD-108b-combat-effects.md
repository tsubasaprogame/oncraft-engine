# TD-108b: Combat Effect Logic

> **Статус (ревизия 2026-10-25):** 🟠 **ЧАСТИЧНО ГОТОВ.** DoT-эффекты реализованы и покрыты тестами (см. §DoT ниже).
> Осталось: `EffectMode` FLAT/STACKING/REPLACE и `checkEffects` — они зависят от TD-108c.
>
> История: на 2026-10-18 было НЕ НАЧАТО.

**Приоритет:** P2
**Зависит от:** TD-108a

## Суть

Реализовать `applyEffects` / `checkEffects` в `WeaponResolver`. Правила FLAT/STACKING/REPLACE.

Проверка уровня — перед выстрелом, на стороне потребителя.

## Решение

### applyEffects в WeaponResolver

```kotlin
private fun applyEffects(shot: Shot, target: Ship) {
    val weaponSpec = shot.weaponSpec
    val targetEffects = combatState.statuses[target.id] ?: emptyList()

    for (effectSpec in weaponSpec.appliesEffects) {
        val existing = targetEffects.find { it.effectId == effectSpec.id }

        val newEffect = when (effectSpec.mode) {
            EffectMode.FLAT -> {
                if (existing != null) {
                    existing.copy(remainingTurns = effectSpec.durationTurns)
                } else {
                    ActiveEffect(
                        effectId = effectSpec.id,
                        sourceShipId = shot.shooterId,
                        sourceModuleId = shot.moduleId,
                        remainingTurns = effectSpec.durationTurns,
                        magnitude = effectSpec.magnitude,
                        stackLevel = 1
                    )
                }
            }
            EffectMode.STACKING -> {
                val newStack = if (existing != null) {
                    if (existing.stackLevel < effectSpec.maxStacks) {
                        existing.copy(
                            stackLevel = existing.stackLevel + 1,
                            magnitude = existing.magnitude + effectSpec.magnitude,
                            remainingTurns = effectSpec.durationTurns
                        )
                    } else {
                        existing  // max stacks reached
                    }
                } else {
                    ActiveEffect(
                        effectId = effectSpec.id,
                        sourceShipId = shot.shooterId,
                        sourceModuleId = shot.moduleId,
                        remainingTurns = effectSpec.durationTurns,
                        magnitude = effectSpec.magnitude,
                        stackLevel = 1
                    )
                }
                newStack
            }
            EffectMode.REPLACE -> {
                ActiveEffect(
                    effectId = effectSpec.id,
                    sourceShipId = shot.shooterId,
                    sourceModuleId = shot.moduleId,
                    remainingTurns = effectSpec.durationTurns,
                    magnitude = effectSpec.magnitude,
                    stackLevel = 1
                )
            }
        }

        // Обновить statuses в CombatState
        val updated = (targetEffects - existing) + newEffect
        combatState = combatState.copy(
            statuses = combatState.statuses + (target.id to updated)
        )
    }
}
```

### checkEffects в WeaponResolver

```kotlin
private fun checkEffects(shot: Shot, target: Ship): DamageModifier {
    val weaponSpec = shot.weaponSpec
    val targetEffects = combatState.statuses[target.id] ?: emptyList()

    for (check in weaponSpec.checksEffects) {
        val activeEffect = targetEffects.find { it.effectId == check.requiredEffectId }
        if (activeEffect != null && activeEffect.magnitude >= check.bonusPercent) {
            if (check.consumesEffect) {
                // Удалить эффект
                val updated = targetEffects.filterNot { it.effectId == check.requiredEffectId }
                combatState = combatState.copy(
                    statuses = combatState.statuses + (target.id to updated)
                )
            }
            return DamageModifier.BONUS
        }
    }
    return DamageModifier.NONE
}
```

### Декремент таймеров

В `CombatEngine.tick()`:

```kotlin
fun tick(tick: Int) {
    // ...
    for ((shipId, effects) in combatState.statuses) {
        val updated = effects.map { effect ->
            if (effect.remainingTurns > 0) {
                effect.copy(remainingTurns = effect.remainingTurns - 1)
            } else {
                effect  // mark for removal
            }
        }.filter { it.remainingTurns > 0 }
        // update statuses
    }
}
```

## Тесты

1. FLAT: накладывается один раз, обновляет таймер.
2. STACKING: растёт до maxStacks, magnitude суммируется.
3. REPLACE: новый вытесняет старый.
4. Декремент: таймер уменьшается на 1 за тик.
5. Удаление: эффект удаляется когда remainingTurns == 0.
6. checkEffects: BONUS применяется при достаточном magnitude.
7. checkEffects + consumesEffect: эффект удаляется после применения бонуса.

## Файлы

- Обновить `:combat-engine/src/.../WeaponResolver.kt`
- Обновить `:combat-engine/src/.../CombatEngine.kt`
- `docs/TD-108b-combat-effects.md`

---

## СТАТУС: DoT РЕАЛИЗОВАН (2026-10-25)

### Что ЕСТЬ в коде

| Компонент | Где |
|---|---|
| `DamageOverTime` (тип, урон, тики, источник) | `:system-state` |
| `DamageOverTimeResolver` (наложение + применение) | `:system-state` |
| `ShipInSpace.effects: List<DamageOverTime>` | `:system-state` |
| `ApplyEffect` в `WeaponSpec.applyEffect` | `:blueprint-model` |
| `Shot.applyEffect` / `ResolvedWeapon.applyEffect` | `:combat-model` |
| Наложение при попадании | `CombatEngine.resolveFire` |
| `DamageOverTimeTask` (priority 30, раз за ход) | `:combat-engine` |
| Регистрация в планировщике | `SystemSession` |

**24 теста:** `DamageOverTimeTest` (17, чистая логика) + `DamageOverTimeTaskTest` (7, интеграция).

### Решения, которые были приняты

**Не стакается по типу — обновляется сильнейшим.** Три пушки одного типа
не должны давать тройной DoT: иначе «огневой» билд становится
единственным рабочим. Разные типы (BURN + BLEED) сосуществуют.

**Приоритет 30 — после боя (10) и регенерации (20).** DoT должен видеть
итог хода, иначе горящий корабль погибал бы до своего хода.

**Абсолютный `tick % 90`, а не интервал планировщика.** Та же причина,
что у `RepairDroidTask`: `CombatTickTask` работает каждый тик и сбрасывает
`lastRunTick`.

**Урон идёт через `DamagePipeline`.** Щит, сопротивление типу и броня
работают на DoT так же, как на выстрелы.

### Что ОСТАЛОСЬ

1. **`EffectMode` (FLAT/STACKING/REPLACE) и `checkEffects`** — не сделаны.
   Реализовано только «сильнейший побеждает», это ближе к REPLACE.
2. **BONUS-эффекты** (баффы на стрелка) — не сделаны, это TD-108c.
3. **Контент:** ни один модуль в `content/modules/*.json` пока не имеет
   `applyEffect`. Механика есть, применять нечем.

### Судьба лута при смерти — НЕ реализовано

Владелец спрашивал про два случая — оба остаются открытыми:

- **Лут с пониженной ценой на барахолке** — `MarketOffer.condition`
  в модели есть, но никем не заполняется и не читается.
- **Квестовые предметы в инвентарь планеты** — `PlayerState.locationInventories`
  есть, но лут туда не попадает: `LootDrop` создаёт предмет на карте.

Оба — отдельные задачи, не часть TD-108b.
