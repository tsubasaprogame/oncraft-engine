# TD-108c: Combat Effect Priority

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — зависит от TD-108b (не начат).

**Приоритет:** P3
**Зависит от:** TD-108b

## Суть

Порядок срабатывания эффектов. Комбо-цепочки (Burning → ракета +50%). Мета-эффекты.

## Решение

### Порядок срабатывания

```kotlin
/**
 * Применяет эффекты в правильном порядке:
 * 1. Damage-over-time (Burning, Radiation)
 * 2. Shield modifiers
 * 3. Weapon damage modifiers
 * 4. Meta-эффекты (комбо-бонусы)
 */
fun applyEffectsInOrder(state: CombatState): CombatState {
    val effectsByPriority = state.allEffects()
        .sortedBy { effect ->
            EffectPriority.of(effect.effectId)
        }

    var current = state
    for (effect in effectsByPriority) {
        current = applySingleEffect(current, effect)
    }
    return current
}

enum class EffectPriority {
    DOT,           // 0 — damage over time
    SHIELD,        // 1 — shield modifiers
    WEAPON,        // 2 — weapon damage
    META,          // 3 — meta-эффекты (комбо)
    DECAY          // 99 — естественный распад
}
```

### Комбо-цепочки

```kotlin
/**
 * Пример: Burning → ракета +50%
 */
data class ComboRule(
    val triggerEffect: String,     // "Burning"
    val targetEffect: String,      // "FireDamage"
    val bonusPercent: Int          // 50
)

object ComboRegistry {
    private val rules: List<ComboRule> = listOf(
        ComboRule("Burning", "FireDamage", 50),
        ComboRule("Radiation", "BioDamage", 30),
        ComboRule("ShieldDown", "CritChance", 20)
    )

    fun getBonuses(activeEffects: List<ActiveEffect>): Map<String, Int> {
        val bonuses = mutableMapOf<String, Int>()
        for (rule in rules) {
            if (activeEffects.any { it.effectId == rule.triggerEffect }) {
                bonuses[rule.targetEffect] = bonuses.getOrDefault(rule.targetEffect, 0) + rule.bonusPercent
            }
        }
        return bonuses
    }
}
```

### Мета-эффекты

```kotlin
/**
 * Эффект, который зависит от других эффектов.
 * Например: "Overcharge" — если есть 3+ стака Burning, +100% к урону.
 */
data class MetaEffect(
    val id: String,
    val requirements: List<MetaRequirement>,
    val bonus: MetaBonus
)

data class MetaRequirement(
    val effectId: String,
    val minStacks: Int,
    val minMagnitude: Int
)

data class MetaBonus(
    val stat: String,    // "damage", "shield", "speed"
    val percent: Int
)
```

### Применение в CombatEngine

```kotlin
fun tick(tick: Int) {
    // 1. Декремент таймеров
    state = decrementTimers(state, tick)

    // 2. Применить эффекты по приоритету
    state = applyEffectsInOrder(state)

    // 3. Проверить комбо
    val bonuses = ComboRegistry.getBonuses(state.allEffects())
    state = applyComboBonuses(state, bonuses)

    // 4. Проверить мета-эффекты
    state = evaluateMetaEffects(state)
}
```

## Тесты

1. DOT применяется раньше shield модификаторов.
2. Комбо-цепочка: Burning → ракета +50%.
3. Несколько комбо суммируются.
4. Мета-эффект: 3+ стака Burning → +100% урон.
5. Порядок детерминирован (sortedBy priority → id).
6. Эффект с нулевым таймером не применяется.

## Файлы

- `:combat-model/src/.../EffectPriority.kt`
- `:combat-model/src/.../ComboRule.kt`
- `:combat-model/src/.../ComboRegistry.kt`
- `:combat-model/src/.../MetaEffect.kt`
- Обновить `:combat-engine/src/.../CombatEngine.kt`
- `docs/TD-108c-effect-priority.md`
