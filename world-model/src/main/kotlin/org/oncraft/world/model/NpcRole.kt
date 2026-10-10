package org.oncraft.world.model

import org.oncraft.system.state.ControllerType

/**
 * Роль NPC — определяет базовое поведение и принадлежность.
 * TD-78 Step 1.
 */
enum class NpcRole {
    TRADER,
    PATROL,
    PIRATE,
    CIVILIAN,
    ALLY,
    RANGER;

    companion object {
        /**
         * Парсит behavior из blueprint (nullable String) в NpcRole.
         * Case-insensitive, fallback to CIVILIAN on null/unknown.
         *
         * TD-79a: заменён valueOf() на явный when с алиасами.
         * Причина: blueprint.behavior — свободная строка (`defensive`, `aggressive`,
         * `idle` и т.п.), а valueOf падал на них → все патрульные становились CIVILIAN.
         *
         * @param behavior Строка из EntityBlueprint.behavior (может быть null)
         * @param logUnknown Callback для логирования неизвестных типов (blueprintId, behavior)
         * @return NpcRole (CIVILIAN если behavior == null или неизвестен)
         */
        fun fromBehavior(
            behavior: String?,
            logUnknown: ((String) -> Unit)? = null
        ): NpcRole {
            if (behavior == null) return CIVILIAN

            return when (behavior.trim().lowercase()) {
                "trader" -> TRADER
                "defensive", "patrol", "guard" -> PATROL
                "aggressive", "pirate", "raider" -> PIRATE
                "civilian", "idle", "hauler" -> CIVILIAN
                "ally", "escort" -> ALLY
                "ranger", "scout" -> RANGER
                else -> {
                    logUnknown?.invoke(behavior)
                    CIVILIAN  // safe fallback
                }
            }
        }

        /**
         * Конвертирует ControllerType обратно в NpcRole.
         * Используется при восстановлении роли из ShipInSpace.controller.
         * TD-78 Step 2.
         */
        fun fromControllerType(controller: ControllerType): NpcRole = when (controller) {
            ControllerType.AI_TRADER -> NpcRole.TRADER
            ControllerType.AI_PATROL -> NpcRole.PATROL
            ControllerType.AI_PIRATE -> NpcRole.PIRATE
            ControllerType.AI_CIVILIAN -> NpcRole.CIVILIAN
            else -> NpcRole.CIVILIAN  // fallback для PLAYER, REMOTE, etc.
        }
    }
}

/**
 * Конвертирует NpcRole в ControllerType для spawn logic.
 * TD-78 Step 2.
 */
fun NpcRole.toControllerType(): ControllerType = when (this) {
    NpcRole.TRADER -> ControllerType.AI_TRADER
    NpcRole.PATROL -> ControllerType.AI_PATROL
    NpcRole.PIRATE -> ControllerType.AI_PIRATE
    NpcRole.CIVILIAN -> ControllerType.AI_CIVILIAN
    NpcRole.ALLY -> ControllerType.AI_CIVILIAN  // TODO: AI_ALLY in Step 7
    NpcRole.RANGER -> ControllerType.AI_CIVILIAN  // TODO: AI_RANGER in Step 7
}
