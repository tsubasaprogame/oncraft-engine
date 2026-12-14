package org.oncraft.uicontrol

/**
 * Allowlist серверных эффектов. `wireId` — стабильная строка протокола,
 * `capability` — единственное право, которое нужно для эффекта.
 */
enum class EffectKind(
    val wireId: String,
    val capability: Capability,
) {
    GRANT_CREDITS("grant_credits", Capability.EFFECT_GRANT_CREDITS),
    SET_FLAG("set_flag", Capability.EFFECT_SET_FLAG),
    SPAWN_PATROL("spawn_patrol", Capability.EFFECT_SPAWN_PATROL),
    BROADCAST_MESSAGE("broadcast_message", Capability.EFFECT_BROADCAST_MESSAGE),
    ;

    companion object {
        private val byWireId: Map<String, EffectKind> =
            entries.associateBy(EffectKind::wireId)

        init {
            check(byWireId.size == entries.size) { "effect wire ids must be unique" }
        }

        fun fromWireId(wireId: String): EffectKind? = byWireId[wireId]
    }
}

/** Типизированный эффект после проверки параметров. */
sealed interface Effect {
    val kind: EffectKind

    data class GrantCredits(val amount: Int) : Effect {
        override val kind: EffectKind get() = EffectKind.GRANT_CREDITS
    }

    data class SetFlag(val key: String, val value: String) : Effect {
        override val kind: EffectKind get() = EffectKind.SET_FLAG
    }

    data class SpawnPatrol(val count: Int) : Effect {
        override val kind: EffectKind get() = EffectKind.SPAWN_PATROL
    }

    data class BroadcastMessage(val text: String) : Effect {
        override val kind: EffectKind get() = EffectKind.BROADCAST_MESSAGE
    }
}

/** Результат разбора запроса на эффект. */
sealed interface EffectParse {
    data class Accepted(val effect: Effect) : EffectParse

    data class Rejected(val error: UiControlError) : EffectParse
}

/**
 * Разбор и валидация параметров эффекта.
 *
 * Параметры приходят парами строк (провод не обязан быть JSON-native), поэтому
 * каталог сам приводит числа и проверяет ключи. Лишний ключ — ошибка, а не
 * молчаливое игнорирование: скрытые поля не должны просачиваться в мир.
 */
object EffectCatalog {
    const val MAX_CREDITS: Int = 1_000_000
    const val MAX_PATROL: Int = 8
    const val MAX_MESSAGE_CHARS: Int = 280
    const val MAX_FLAG_KEY_CHARS: Int = 64
    const val MAX_FLAG_VALUE_CHARS: Int = 128

    private val FLAG_KEY = Regex("[a-z][a-z0-9_.-]{0,${MAX_FLAG_KEY_CHARS - 1}}")
    private val GRANT_CREDITS_KEYS = setOf("amount")
    private val SET_FLAG_KEYS = setOf("key", "value")
    private val SPAWN_PATROL_KEYS = setOf("count")
    private val BROADCAST_MESSAGE_KEYS = setOf("text")

    val kinds: List<EffectKind> get() = EffectKind.entries

    fun parse(wireId: String, params: Map<String, String>): EffectParse {
        val kind = EffectKind.fromWireId(wireId)
            ?: return EffectParse.Rejected(UiControlError.UnknownEffect)
        val expected = keysOf(kind)
        if (params.keys != expected) {
            return EffectParse.Rejected(UiControlError.BadParams)
        }
        return when (kind) {
            EffectKind.GRANT_CREDITS -> parseCredits(params)
            EffectKind.SET_FLAG -> parseFlag(params)
            EffectKind.SPAWN_PATROL -> parsePatrol(params)
            EffectKind.BROADCAST_MESSAGE -> parseMessage(params)
        }.let { parsed ->
            parsed ?: EffectParse.Rejected(UiControlError.BadParams)
        }
    }

    private fun keysOf(kind: EffectKind): Set<String> = when (kind) {
        EffectKind.GRANT_CREDITS -> GRANT_CREDITS_KEYS
        EffectKind.SET_FLAG -> SET_FLAG_KEYS
        EffectKind.SPAWN_PATROL -> SPAWN_PATROL_KEYS
        EffectKind.BROADCAST_MESSAGE -> BROADCAST_MESSAGE_KEYS
    }

    private fun parseCredits(params: Map<String, String>): EffectParse.Accepted? {
        val amount = params["amount"]?.toIntOrNull() ?: return null
        if (amount !in 1..MAX_CREDITS) return null
        return EffectParse.Accepted(Effect.GrantCredits(amount))
    }

    private fun parseFlag(params: Map<String, String>): EffectParse.Accepted? {
        val key = params["key"] ?: return null
        val value = params["value"] ?: return null
        if (!FLAG_KEY.matches(key)) return null
        if (value.isEmpty() || value.length > MAX_FLAG_VALUE_CHARS) return null
        if (value.any(Char::isISOControl)) return null
        return EffectParse.Accepted(Effect.SetFlag(key, value))
    }

    private fun parsePatrol(params: Map<String, String>): EffectParse.Accepted? {
        val count = params["count"]?.toIntOrNull() ?: return null
        if (count !in 1..MAX_PATROL) return null
        return EffectParse.Accepted(Effect.SpawnPatrol(count))
    }

    private fun parseMessage(params: Map<String, String>): EffectParse.Accepted? {
        val text = params["text"]?.trim() ?: return null
        if (text.isEmpty() || text.length > MAX_MESSAGE_CHARS) return null
        if (text.any(Char::isISOControl)) return null
        return EffectParse.Accepted(Effect.BroadcastMessage(text))
    }
}
