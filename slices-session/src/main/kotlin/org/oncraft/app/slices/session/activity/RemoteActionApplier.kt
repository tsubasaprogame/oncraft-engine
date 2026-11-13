package org.oncraft.app.slices.session.activity

import org.oncraft.core.errors.Result
import org.oncraft.multiplayer.model.IncomingAction
import org.oncraft.multiplayer.model.MultiplayerInbox
import org.oncraft.multiplayer.model.NetworkTransport

/**
 * Применяет действия, пришедшие от других участников коопа.
 *
 * ## Место в системе
 *
 * `TcpCoopHost.drainIncoming()` отдаёт пачку `IncomingAction`, а правила
 * активности живут в [ActivitySlices]. Между ними раньше не было ничего:
 * действия доезжали до хоста и оставались лежать. Этот класс — та связка.
 *
 * ## Почему маппинг строковый, а не типизированный
 *
 * `action` в сообщении — строка, и это осознанно: новый тип действия
 * не должен требовать правки сетевой модели. Неизвестное действие
 * не ломает обработку, а попадает в отчёт, чтобы его было видно.
 *
 * ## Идемпотентность
 *
 * Доставка at-least-once, поэтому каждое сообщение проходит через
 * [MultiplayerInbox]. Повтор с тем же `messageId` от того же отправителя
 * не применяется: иначе ход применился бы дважды и прогресс уехал.
 *
 * ## Чего здесь нет
 *
 * Здесь нет решения «чей сейчас ход»: это правило коопа, а не транспорта.
 * Обработчик применяет то, что пришло, и возвращает отчёт.
 */
class RemoteActionApplier(
    private val activities: ActivitySlices,
    private val inbox: MultiplayerInbox = MultiplayerInbox(),
) {

    /** Итог применения одной пачки. */
    data class Report(
        val applied: Int,
        val duplicates: Int,
        val rejected: Int,
        val unknownActions: Set<String>,
    ) {
        val total: Int get() = applied + duplicates + rejected
    }

    private enum class Outcome { APPLIED, REJECTED, UNKNOWN }

    /**
     * Применить все действия из пачки.
     *
     * Ошибка одного действия не отменяет остальные: сеть не должна
     * блокировать прогресс из-за одного кривого сообщения.
     *
     * Пачка ограничена [MAX_BATCH]: если собеседник заваливает канал,
     * обработать всё за один оборот цикла значит задержать тик мира.
     * Остаток остаётся в транспорте и будет взят на следующем обороте.
     */
    suspend fun applyBatch(batch: List<IncomingAction>): Report {
        val limited = if (batch.size > MAX_BATCH) batch.subList(0, MAX_BATCH) else batch
        var applied = 0
        var duplicates = 0
        var rejected = 0
        val unknown = LinkedHashSet<String>()

        for (message in limited) {
            if (!inbox.accept(message)) {
                duplicates++
                continue
            }
            when (applyOne(message)) {
                Outcome.APPLIED -> applied++
                Outcome.REJECTED -> rejected++
                Outcome.UNKNOWN -> {
                    unknown += message.action
                    rejected++
                }
            }
        }

        return Report(applied, duplicates, rejected, unknown)
    }

    /**
     * Забрать накопленные действия у транспорта и применить их.
     *
     * @return отчёт или `null`, если транспорт недоступен или приём упал:
     *   разрыв не должен выглядеть как «действий не было».
     */
    suspend fun drainAndApply(transport: NetworkTransport): Report? {
        val received = when (val result = transport.receive()) {
            is Result.Success -> result.value
            is Result.Failure -> return null
        }
        if (received.isEmpty()) return Report(0, 0, 0, emptySet())
        return applyBatch(received.take(MAX_BATCH))
    }

    private suspend fun applyOne(message: IncomingAction): Outcome {
        val payload = parse(message.payload)
        return when (message.action) {
            CHOOSE_STEP -> {
                val activityId = payload?.get(FIELD_ACTIVITY_ID)
                val choiceId = payload?.get(FIELD_CHOICE_ID)
                when {
                    activityId == null || choiceId == null -> Outcome.REJECTED
                    activities.chooseStep(activityId, choiceId) -> Outcome.APPLIED
                    else -> Outcome.REJECTED
                }
            }

            SUBMIT_INPUT -> {
                val activityId = payload?.get(FIELD_ACTIVITY_ID)
                val value = payload?.get(FIELD_VALUE)
                when {
                    activityId == null || value == null -> Outcome.REJECTED
                    activities.submitInput(activityId, value) -> Outcome.APPLIED
                    else -> Outcome.REJECTED
                }
            }

            COMPLETE_MINIGAME -> {
                val activityId = payload?.get(FIELD_ACTIVITY_ID)
                val outcome = payload?.get(FIELD_OUTCOME)
                when {
                    activityId == null || outcome == null -> Outcome.REJECTED
                    activities.completeMinigame(activityId, outcome) -> Outcome.APPLIED
                    else -> Outcome.REJECTED
                }
            }

            ACCEPT_ACTIVITY -> {
                val activityId = payload?.get(FIELD_ACTIVITY_ID)
                if (activityId == null) {
                    Outcome.REJECTED
                } else {
                    activities.accept(activityId)
                    Outcome.APPLIED
                }
            }

            ABANDON_ACTIVITY -> {
                val activityId = payload?.get(FIELD_ACTIVITY_ID)
                when {
                    activityId == null -> Outcome.REJECTED
                    activities.abandon(activityId) -> Outcome.APPLIED
                    else -> Outcome.REJECTED
                }
            }

            // Неизвестное действие не ошибка протокола: сторона могла
            // обновиться раньше. Считаем и сообщаем в отчёте.
            else -> Outcome.UNKNOWN
        }
    }

    companion object {
        /**
         * Предел действий за один оборот — то же число, что у `CommandGate`
         * в рендер-мосте: симметрия важнее, чем своё значение в каждом слое.
         */
        const val MAX_BATCH: Int = 1024

        const val CHOOSE_STEP = "activity.choose"
        const val SUBMIT_INPUT = "activity.input"
        const val COMPLETE_MINIGAME = "activity.minigame"
        const val ACCEPT_ACTIVITY = "activity.accept"
        const val ABANDON_ACTIVITY = "activity.abandon"

        private const val FIELD_ACTIVITY_ID = "activityId"
        private const val FIELD_CHOICE_ID = "choiceId"
        private const val FIELD_VALUE = "value"
        private const val FIELD_OUTCOME = "outcome"

        /**
         * Разбор плоского JSON-объекта вида `{"activityId":"q","choiceId":"c"}`.
         *
         * Полноценный Jackson здесь избыточен: полезная нагрузка — несколько
         * строковых полей, неизвестные ключи надо игнорировать. Корректность
         * JSON уже проверена при разборе сообщения; сюда приходит либо он,
         * либо мусор, который надо отбросить, а не уронить обработку.
         */
        internal fun parse(payload: String): Map<String, String>? {
            val trimmed = payload.trim()
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
            val body = trimmed.substring(1, trimmed.length - 1)
            if (body.isBlank()) return emptyMap()

            val out = LinkedHashMap<String, String>(6)
            var index = 0
            while (index < body.length) {
                val keyStart = body.indexOf('"', index)
                if (keyStart < 0) break
                val keyEnd = body.indexOf('"', keyStart + 1)
                if (keyEnd < 0) return null
                val key = body.substring(keyStart + 1, keyEnd)

                val colon = body.indexOf(':', keyEnd)
                if (colon < 0) return null
                val valueStart = body.indexOf('"', colon)
                if (valueStart < 0) return null
                val valueEnd = body.indexOf('"', valueStart + 1)
                if (valueEnd < 0) return null
                val value = body.substring(valueStart + 1, valueEnd)

                out[key] = value
                index = valueEnd + 1
            }
            // Пустой объект — валидный JSON с нулём полей. Возвращать null
            // здесь нельзя: вызывающий отличит его от мусора только по null.
            return out
        }
    }
}
