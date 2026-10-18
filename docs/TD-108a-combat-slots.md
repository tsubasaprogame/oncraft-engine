# TD-108a: Combat Slots (Effects + Targeting + DamageDistributor)

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `EffectSpec`, `ActiveEffect`, `TargetMode`, `DamageDistributor` — 0 вхождений в коде (TD-153, блокер перед TD-20).

**Приоритет:** P0 (до завершения MVP боя)
**Оценка:** 3–4 ч
**Блокирует:** TD-108b, TD-108c, TD-109b

## Суть

Заложить слоты до контента. Три оси:

1. **Effects** — что накладывает.
2. **Targeting** — кого задевает.
3. **DamageDistributor** — как распределяется урон.

---

## 1. Effects — слоты

### EffectSpec

```kotlin
// :combat-model
data class EffectSpec(
    val id: String,
    val mode: EffectMode = EffectMode.FLAT,
    val durationTurns: Int,
    val magnitude: Int,
    val maxStacks: Int = 1
)

enum class EffectMode {
    FLAT,      // один экземпляр, фиксированный бонус
    STACKING,  // уровни, magnitude растёт
    REPLACE    // новый вытесняет старый
}
```

### EffectCheck

```kotlin
data class EffectCheck(
    val requiredEffectId: String,
    val bonusPercent: Int,
    val consumesEffect: Boolean
)
```

### ActiveEffect

```kotlin
data class ActiveEffect(
    val effectId: String,
    val sourceShipId: ShipId,
    val sourceModuleId: String?,   // ← атрибуция
    val remainingTurns: Int,
    val magnitude: Int,
    val stackLevel: Int = 1
)
```

### Поля в ModuleBlueprint

(не только в WeaponSpec — эффекты могут быть у любого модуля)

```kotlin
val appliesEffects: List<EffectSpec> = emptyList()
val checksEffects: List<EffectCheck> = emptyList()
```

### Поле в CombatState

```kotlin
val statuses: Map<ShipId, List<ActiveEffect>> = emptyMap()
```

---

## 2. Targeting — слоты

### WeaponSpec — новые поля

```kotlin
data class WeaponSpec(
    // ... существующее ...
    val targeting: TargetMode = TargetMode.SINGLE,
    val pierceCount: Int = 1,
    val splashRadius: Float = 0f,
    val chainCount: Int = 1,
    val chainFalloff: Float = 1.0f,
    val auraRadius: Float = 0f
)

enum class TargetMode {
    SINGLE,   // MVP работает
    PIERCE,   // заглушка
    SPLASH,   // заглушка
    CHAIN,    // заглушка
    AURA      // заглушка (не выстрел)
}
```

---

## 3. DamageDistributor — слоты

```kotlin
fun interface DamageDistributor {
    fun distribute(
        baseDamage: Int,
        origin: Position,
        target: Ship,
        state: CombatState
    ): Map<ShipId, Int>
}
```

**MVP:** только `SingleTargetDistributor`.
**TD-109b:** `PierceDistributor`, `SplashDistributor`, `ChainDistributor`.

---

## 4. Заглушки в WeaponResolver

```kotlin
private fun applyEffects(shot: Shot, target: Ship) {
    // TODO TD-108b
}

private fun checkEffects(shot: Shot, target: Ship): DamageModifier =
    DamageModifier.NONE  // заглушка

// Все режимы → SINGLE
val distributor: DamageDistributor = when (spec.targeting) {
    TargetMode.SINGLE -> SingleTargetDistributor
    TargetMode.PIERCE -> SingleTargetDistributor  // TODO TD-109b
    TargetMode.SPLASH -> SingleTargetDistributor  // TODO TD-109b
    TargetMode.CHAIN  -> SingleTargetDistributor  // TODO TD-109b
    TargetMode.AURA   -> {}                        // не выстрел
}
```

---

## Тесты (обязательны)

1. **Round-trip JSON** новых полей (`appliesEffects`, `checksEffects`, `targeting`, `pierceCount`, `splashRadius`, `chainCount`, `chainFalloff`, `auraRadius`).
2. **Старый JSON** без полей грузится (default values).
3. **Старый save** открывается (backward compatibility `CombatState.statuses = emptyMap()`).

---

## Файлы

- `:combat-model/src/.../EffectSpec.kt`
- `:combat-model/src/.../EffectMode.kt`
- `:combat-model/src/.../EffectCheck.kt`
- `:combat-model/src/.../ActiveEffect.kt`
- `:combat-model/src/.../TargetMode.kt`
- `:combat-model/src/.../DamageDistributor.kt`
- `:combat-model/src/.../SingleTargetDistributor.kt`
- Обновить `:combat-model/src/.../ModuleBlueprint.kt`
- Обновить `:combat-model/src/.../WeaponSpec.kt`
- Обновить `:combat-model/src/.../CombatState.kt`
- Обновить `:combat-engine/src/.../WeaponResolver.kt`
- `docs/TD-108a-combat-slots.md`
