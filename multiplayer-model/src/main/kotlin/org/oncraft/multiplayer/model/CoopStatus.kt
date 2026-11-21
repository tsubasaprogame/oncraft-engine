package org.oncraft.multiplayer.model

/**
 * Состояние кооперативной сессии, каким его видит интерфейс.
 *
 * ## Зачем отдельно от [MultiplayerState]
 *
 * [MultiplayerState] описывает **правила**: чей ход, какая инициатива,
 * кто чего ждёт. Интерфейсу это нужно не целиком: ему нужно ответить
 * на три вопроса — я в сессии или один, кто ещё в ней, и можно ли
 * мне сейчас действовать.
 *
 * Смешивать нельзя: правила меняются при каждом ходе, а панель
 * перерисовывается по факту изменения. Отдельный снапшот позволяет
 * сравнивать его структурно и не дёргать отрисовку на каждое поле.
 *
 * ## Почему `canAct` вычисляется здесь
 *
 * «Можно ли действовать» — это следствие правил, а не новое правило.
 * Если бы каждая панель считала это сама, они разошлись бы: одна
 * показывала бы кнопку доступной, другая её же блокировала. Логика
 * в одном месте, панель только читает.
 *
 * @param connected есть ли живое соединение прямо сейчас
 * @param localPlayerId кто я в сессии; пусто, пока соединение не установлено
 * @param participants все участники, включая отключённых
 * @param online те, кто на связи; отключённый участник остаётся в сессии
 * @param canAct можно ли мне действовать прямо сейчас
 * @param blockedReason почему нельзя; `null`, если `canAct` истинно
 */
data class CoopStatus(
    val connected: Boolean = false,
    val localPlayerId: String = "",
    val participants: List<String> = emptyList(),
    val online: List<String> = emptyList(),
    val canAct: Boolean = true,
    val blockedReason: String? = null,
) {
    /** Сессия в одиночном режиме либо кооп ещё не подключён. */
    val isSolo: Boolean get() = participants.size <= 1

    /** Сколько участников на связи, не считая меня. */
    val othersOnline: Int get() = online.count { it != localPlayerId }

    companion object {
        /** Состояние по умолчанию: одиночная игра или кооп не подключён. */
        val SOLO = CoopStatus()

        /**
         * Собрать статус по правилам сессии.
         *
         * @param onlineIds кто на связи; `null` означает «правила не знают
         *   о связи» — тогда все участники считаются на связи, кроме
         *   случаев, когда список пуст и сессия одиночная
         */
        fun of(
            state: MultiplayerState?,
            connected: Boolean = false,
            onlineIds: Set<String>? = null,
        ): CoopStatus {
            if (state == null) return SOLO.copy(connected = connected)

            val participants = state.players.map { it.id }
            val online = when {
                onlineIds != null -> participants.filter { it in onlineIds }
                else -> participants
            }

            val block = blockReason(state, state.localPlayerId)
            return CoopStatus(
                connected = connected,
                localPlayerId = state.localPlayerId,
                participants = participants,
                online = online,
                canAct = block == null,
                blockedReason = block,
            )
        }

        /**
         * Причина, по которой локальный игрок не может действовать.
         *
         * @return `null`, если действовать можно
         */
        fun blockReason(state: MultiplayerState, playerId: String): String? = when (state) {
            is MultiplayerState.Single -> null
            is MultiplayerState.TurnBased ->
                if (state.currentTurnPlayerId == playerId) null
                else "Сейчас ход ${state.currentTurnPlayerId}"
            is MultiplayerState.Bg3 -> bg3BlockReason(state, playerId)
            is MultiplayerState.Async ->
                if (playerId in state.submittedPlayerIds) "Ход уже сдан, ждём остальных"
                else null
        }

        private fun bg3BlockReason(state: MultiplayerState.Bg3, playerId: String): String? {
            if (state.paused) return "Бой на паузе"
            val current = state.initiative.getOrNull(state.currentInitiativeIndex)?.playerId
                ?: return null
            return if (current == playerId) null else "Сейчас ход $current"
        }
    }
}
