# TD-93: Перки капитана

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `CaptainPerk` — 0 вхождений; сознательно после кампании.

**Приоритет:** 🟢 (после кампании, только когда кор-луп живой)
**Оценка:** 2-3 недели + баланс

## Суть

Не корабля. Капитана.

Диалоговые: «Убедить торговца», «Запугать патруль», «Взломать станцию».

Не боевые. Отдельный слой прогрессии.

## Решение

### CaptainPerk

```kotlin
/**
 * Перк капитана — диалоговый/социальный навык.
 * Не боевой, не корабельный.
 */
data class CaptainPerk(
    val id: String,
    val name: String,
    val description: String,
    val tier: Int,              // 1-5
    val category: PerkCategory,
    val effect: PerkEffect
)

enum class PerkCategory {
    DIPLOMACY,   // убеждение, дипломатия
    INTIMIDATION, // запугивание, требования
    HACKING,     // взлом станций, дверей
    TRADING,     // торг, цены
    STEALTH,     // уклонение от досмотра
    LEADERSHIP   // мораль экипажа
}
```

### PerkEffect

```kotlin
sealed interface PerkEffect {
    /** Увеличить шанс успешного диалога. */
    data class DialogueChance(
        val dialogueType: String,
        val bonusPercent: Int
    ) : PerkEffect

    /** Снизить цену на рынке. */
    data class PriceDiscount(
        val marketType: String,
        val discountPercent: Int
    ) : PerkEffect

    /** Шанс взлома без аларма. */
    data class SilentHack(
        val facilityType: String,
        val successChance: Int
    ) : PerkEffect

    /** Увеличить лимит репутации для старта диалога. */
    data class ReputationThreshold(
        val minReputation: Int
    ) : PerkEffect
}
```

### CaptainPerkTree

```kotlin
/**
 * Дерево перков капитана.
 * Каждый перк требует предыдущий.
 */
data class CaptainPerkTree(
    val playerId: String,
    val unlockedPerks: Set<String> = emptySet(),
    val perkPointsSpent: Int = 0,
    val perkPointsAvailable: Int = 3  // за уровень
) {
    /** Разблокировать перк. */
    fun unlock(perkId: String, perks: Map<String, CaptainPerk>): CaptainPerkTree {
        val perk = perks[perkId] ?: return this
        val requirements = perk.requirements ?: emptyList()

        if (!requirements.all { unlockedPerks.contains(it) }) {
            return this  // требования не выполнены
        }

        if (perkPointsAvailable <= 0) return this

        return copy(
            unlockedPerks = unlockedPerks + perkId,
            perkPointsSpent = perkPointsSpent + 1,
            perkPointsAvailable = perkPointsAvailable - 1
        )
    }

    /** Проверить, можно ли разблокировать перк. */
    fun canUnlock(perkId: String, perks: Map<String, CaptainPerk>): Boolean {
        val perk = perks[perkId] ?: return false
        return perk.requirements.all { unlockedPerks.contains(it) } &&
            perkPointsAvailable > 0
    }
}
```

### Примеры перков

```kotlin
object CaptainPerks {
    val DIPLOMACY = mapOf(
        "persuade_trader" to CaptainPerk(
            id = "persuade_trader",
            name = "Убедить торговца",
            description = "Снижает цены на 10% в торговых станциях",
            tier = 1,
            category = PerkCategory.DIPLOMACY,
            effect = PerkEffect.PriceDiscount("trader", 10),
            requirements = emptySet()
        ),
        "persuade_trader_2" to CaptainPerk(
            id = "persuade_trader_2",
            name = "Убедить торговца II",
            description = "Снижает цены на 20% в торговых станциях",
            tier = 2,
            category = PerkCategory.DIPLOMACY,
            effect = PerkEffect.PriceDiscount("trader", 20),
            requirements = setOf("persuade_trader")
        ),
        "intimidate_patrol" to CaptainPerk(
            id = "intimidate_patrol",
            name = "Запугать патруль",
            description = "Патруль отступает при встрече (30% шанс)",
            tier = 1,
            category = PerkCategory.INTIMIDATION,
            effect = PerkEffect.DialogueChance("patrol_encounter", 30),
            requirements = emptySet()
        ),
        "hack_station" to CaptainPerk(
            id = "hack_station",
            name = "Взломать станцию",
            description = "Безалармовый доступ к закрытым зонам (15% шанс)",
            tier = 1,
            category = PerkCategory.HACKING,
            effect = PerkEffect.SilentHack("restricted", 15),
            requirements = emptySet()
        )
    )
}
```

### PerkEngine

```kotlin
class CaptainPerkEngine(
    private val perkTree: CaptainPerkTree,
    private val perks: Map<String, CaptainPerk>
) {
    /** Получить бонус для диалога. */
    fun dialogueBonus(dialogueType: String): Int {
        return perks.values
            .filter { it.id in perkTree.unlockedPerks }
            .filterIsInstance<PerkEffect.DialogueChance>()
            .filter { it.dialogueType == dialogueType }
            .sumOf { it.bonusPercent }
    }

    /** Получить скидку для рынка. */
    fun priceDiscount(marketType: String): Int {
        return perks.values
            .filter { it.id in perkTree.unlockedPerks }
            .filterIsInstance<PerkEffect.PriceDiscount>()
            .filter { it.marketType == marketType }
            .sumOf { it.discountPercent }
    }

    /** Шанс бесшумного взлома. */
    fun silentHackChance(facilityType: String): Int {
        return perks.values
            .filter { it.id in perkTree.unlockedPerks }
            .filterIsInstance<PerkEffect.SilentHack>()
            .filter { it.facilityType == facilityType }
            .maxOfOrNull { it.successChance } ?: 0
    }
}
```

## Файлы

- `:perk-model/src/.../CaptainPerk.kt`
- `:perk-model/src/.../PerkEffect.kt`
- `:perk-model/src/.../CaptainPerkTree.kt`
- `:perk-engine/src/.../CaptainPerkEngine.kt`
- `:perk-engine/src/.../CaptainPerks.kt`
- `docs/TD-93-captain-perks.md`
