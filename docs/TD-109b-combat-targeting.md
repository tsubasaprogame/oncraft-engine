# TD-109b: Combat Targeting Logic

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `PierceDistributor`/`SplashDistributor`/`ChainDistributor` — 0 вхождений; зависит от TD-108a.

**Приоритет:** P2
**Зависит от:** TD-108a

## Суть

Реализовать PIERCE, SPLASH, CHAIN, AURA. Каждый — свой `DamageDistributor`. По одному за раз, с тестами.

## Решение

### Расчёт falloff

Falloff зафиксирован один (не каждый distributor свой):

| Режим | Формула |
|---|---|
| PIERCE | `base * falloff^n` |
| SPLASH | `base * (1 - dist/radius)` |
| CHAIN | `base * falloff^n` |

### SingleTargetDistributor (MVP)

```kotlin
object SingleTargetDistributor : DamageDistributor {
    override fun distribute(
        baseDamage: Int,
        origin: Position,
        target: Ship,
        state: CombatState
    ): Map<ShipId, Int> = mapOf(target.id to baseDamage)
}
```

### PierceDistributor

```kotlin
object PierceDistributor : DamageDistributor {
    override fun distribute(
        baseDamage: Int,
        origin: Position,
        target: Ship,
        state: CombatState
    ): Map<ShipId, Int> {
        val spec = target.weaponSpec  // pierceCount, chainFalloff
        val targets = state.shipsInRange(origin, range = spec.range)
            .filter { it.id != target.id }
            .sortedBy { it.id }         // детерминизм

        val damage = mutableMapOf<ShipId, Int>()
        var currentDamage = baseDamage

        for ((i, ship) in targets.withIndex()) {
            if (i >= spec.pierceCount) break
            currentDamage = (currentDamage * spec.chainFalloff.toInt()).coerceAtLeast(1)
            damage[ship.id] = currentDamage
        }
        return damage
    }
}
```

Формула: `base * falloff^n`, где n — индекс цели (0-based).

### SplashDistributor

```kotlin
object SplashDistributor : DamageDistributor {
    override fun distribute(
        baseDamage: Int,
        origin: Position,
        target: Ship,
        state: CombatState
    ): Map<ShipId, Int> {
        val spec = target.weaponSpec
        val radius = spec.splashRadius

        val targets = state.shipsInRange(origin, radius)
            .sortedBy { it.distanceTo(origin).toInt() }
            .thenBy { it.id }            // детерминизм

        val damage = mutableMapOf<ShipId, Int>()
        for (ship in targets) {
            val dist = ship.distanceTo(origin).toFloat()
            val falloff = 1f - (dist / radius).coerceIn(0f, 1f)
            damage[ship.id] = (baseDamage * falloff).toInt().coerceAtLeast(1)
        }
        return damage
    }
}
```

Формула: `base * (1 - dist/radius)`.

### ChainDistributor

```kotlin
object ChainDistributor : DamageDistributor {
    override fun distribute(
        baseDamage: Int,
        origin: Position,
        target: Ship,
        state: CombatState
    ): Map<ShipId, Int> {
        val spec = target.weaponSpec
        val targets = state.shipsInRange(origin, range = spec.range)
            .filter { it.id != target.id }
            .sortedBy { it.distanceTo(origin).toInt() }  // distance → id → rng
            .thenBy { it.id }

        val damage = mutableMapOf<ShipId, Int>()
        var currentTarget = target
        var currentDamage = baseDamage

        for (i in 0 until spec.chainCount) {
            val next = targets
                .filter { !damage.containsKey(it.id) }
                .filter { it.distanceTo(currentTarget.position) < spec.range }
                .minByOrNull { it.distanceTo(currentTarget.position) }

            if (next != null) {
                currentDamage = (currentDamage * spec.chainFalloff.toInt()).coerceAtLeast(1)
                damage[next.id] = currentDamage
                currentTarget = next
            } else break
        }
        return damage
    }
}
```

Формула: `base * falloff^n`, где n — номер прыжка цепи.

### Aura (не выстрел)

```kotlin
object AuraDistributor : DamageDistributor {
    /**
     * Aura — не выстрел, а персистентный эффект в зоне.
     * Применяется в CombatEngine.tick(), не в WeaponResolver.
     */
    override fun distribute(
        baseDamage: Int,
        origin: Position,
        target: Ship,
        state: CombatState
    ): Map<ShipId, Int> = emptyMap()  // заглушка
}
```

## Детерминизм

Сортировка: **distance → id → rng(seeded)**.

```kotlin
targets
    .sortedBy { it.distanceTo(origin).toInt() }
    .thenBy { it.id }
    .let { list ->
        if (useRng) list.shuffled(seed) else list
    }
```

## Обновление WeaponResolver

```kotlin
val distributor: DamageDistributor = when (spec.targeting) {
    TargetMode.SINGLE -> SingleTargetDistributor
    TargetMode.PIERCE -> PierceDistributor
    TargetMode.SPLASH -> SplashDistributor
    TargetMode.CHAIN  -> ChainDistributor
    TargetMode.AURA   -> AuraDistributor
}
```

## Тесты (каждый distributor отдельно)

1. **SingleTargetDistributor**: 1 цель, полный урон.
2. **PierceDistributor**: n целей, falloff^n.
3. **PierceDistributor**: pierceCount = 0 → 0 целей.
4. **SplashDistributor**: центр — полный урон.
5. **SplashDistributor**: край — 50% урона.
6. **SplashDistributor**: за пределами — 0 урона.
7. **ChainDistributor**: цепочка из 3 целей.
8. **ChainDistributor**: разрыв цепи → остановка.
9. **AuraDistributor**: заглушка, не ломает бой.
10. **Детерминизм**: одинаковый результат при одинаковом seed.

## Файлы

- `:combat-model/src/.../PierceDistributor.kt`
- `:combat-model/src/.../SplashDistributor.kt`
- `:combat-model/src/.../ChainDistributor.kt`
- `:combat-model/src/.../AuraDistributor.kt`
- Обновить `:combat-engine/src/.../WeaponResolver.kt`
- `docs/TD-109b-combat-targeting.md`
