package org.oncraft.uicontrol

/**
 * Роль принципала, который обращается к контуру управления.
 *
 * Роль **никогда** не приходит от клиента как утверждение о себе: её назначает
 * сервер по capability-токену или локальный хост по своему токену. Клиентское
 * поле `role` игнорируется.
 */
enum class UiRole {
    /** Обычный игрок: свой UI и наблюдение, без серверных эффектов. */
    PLAYER,

    /** Только наблюдение: снапшоты и чтение UI, без UI-действий и эффектов. */
    SPECTATOR,

    /** Серверный распорядитель: эффекты по allowlist, без UI-действий клиента. */
    DIRECTOR,

    /** Тестовый стенд: UI-действия, наблюдение и безопасные broadcast-эффекты. */
    TESTER,
}

/**
 * Права, которые роль получает на сервере. Набор закрытый: новое право
 * добавляется вместе с тестом отказа для каждой роли.
 */
enum class Capability {
    /** Нажимать действия, реально нарисованные в UI-документе. */
    UI_ACT,

    /** Читать состояние клиента, экран и список действий. */
    OBSERVE,

    /** Выдать кредиты. */
    EFFECT_GRANT_CREDITS,

    /** Записать глобальный флаг. */
    EFFECT_SET_FLAG,

    /** Создать патруль. */
    EFFECT_SPAWN_PATROL,

    /** Отправить сообщение в чат/баннер. */
    EFFECT_BROADCAST_MESSAGE,
}

/** Аутентифицированный участник контура. */
data class Principal(
    /** Идентификатор принципала на сервере; не пустой. */
    val id: String,
    val role: UiRole,
) {
    init {
        require(id.isNotBlank()) { "principal id must not be blank" }
    }

    fun capabilities(): Set<Capability> = RoleCapabilities.of(role)

    fun can(capability: Capability): Boolean = capability in capabilities()
}

/** Единственная матрица «роль → права». Других источников прав нет. */
object RoleCapabilities {
    private val byRole: Map<UiRole, Set<Capability>> = mapOf(
        UiRole.PLAYER to setOf(Capability.UI_ACT, Capability.OBSERVE),
        UiRole.SPECTATOR to setOf(Capability.OBSERVE),
        UiRole.DIRECTOR to setOf(
            Capability.OBSERVE,
            Capability.EFFECT_GRANT_CREDITS,
            Capability.EFFECT_SET_FLAG,
            Capability.EFFECT_SPAWN_PATROL,
            Capability.EFFECT_BROADCAST_MESSAGE,
        ),
        UiRole.TESTER to setOf(
            Capability.UI_ACT,
            Capability.OBSERVE,
            Capability.EFFECT_BROADCAST_MESSAGE,
        ),
    )

    init {
        val missing = UiRole.entries.filterNot(byRole::containsKey)
        check(missing.isEmpty()) { "roles without a capability row: $missing" }
    }

    fun of(role: UiRole): Set<Capability> = byRole.getValue(role)
}

/** Проверка прав без побочных эффектов. */
object UiControlPolicy {
    /** `null` — действие разрешено; иначе стабильная причина отказа. */
    fun check(principal: Principal, capability: Capability): UiControlError? =
        if (principal.can(capability)) null else UiControlError.NotPermitted

    /** Проверка права на конкретный эффект каталога. */
    fun check(principal: Principal, kind: EffectKind): UiControlError? =
        check(principal, kind.capability)
}
