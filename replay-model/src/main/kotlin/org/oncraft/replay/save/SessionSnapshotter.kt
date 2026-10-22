package org.oncraft.replay.save

import org.oncraft.player.model.PlayerState
import org.oncraft.replay.model.LoggedCommand
import org.oncraft.system.state.SystemState

/**
 * TD-230 Фаза 3: снятие и восстановление снапшота сессии.
 *
 * ## Границы ответственности
 *
 * `AutoSaveService` умеет только писать и читать файл. Он не знает, что такое
 * `SystemState` — иначе `:replay-model` пришлось бы тянуть игровые модули и
 * зависеть от них. Поэтому снимок состояния делает **этот** класс, живущий
 * там, где игровая модель доступна.
 *
 * ## Ключевое свойство: воспроизводимость снимка
 *
 * `SystemState` — immutable data class с `Map`-полями. При сериализации Jackson
 * с `ORDER_MAP_ENTRIES_BY_KEYS` даёт стабильный порядок ключей, значит один и
 * тот же снапшот даёт один и тот же JSON. Без этого сравнение хэшей в Фазе 5
 * было бы бессмысленным.
 *
 * ## Что НЕ входит в снапшот
 *
 * - `InstanceRegistry` (NPC-инстансы) — отдельный стор, живёт вне сессии.
 *   **Известное ограничение:** реплей NPC-перемещений между системами
 *   потребует его тоже. Помечено в TD-230 §8.
 * - `CombatState` — производное от `SystemState` + команд; восстанавливается
 *   реплеем, дублировать его в снапшоте нельзя (два источника истины).
 */
class SessionSnapshotter(
    private val service: AutoSaveService,
) {

    /**
     * Снять снапшот.
     *
     * @param commands команды **после** тика снапшота — обрезаются самим
     *   сервисом записи лога, здесь только передаются в файл
     * @return `null` при ошибке сериализации: вызывающий продолжает игру
     */
    fun capture(
        state: SystemState,
        player: PlayerState.Active?,
        seed: Long,
        commands: List<LoggedCommand> = emptyList(),
        createdAtUtc: String = "",
    ): AutoSave? = try {
        val playerJson = player?.let { service.toJson(it) } ?: "{}"
        val stateJson = service.toJson(state)
        AutoSave(
            tick = state.tick,
            seed = seed,
            systemId = state.systemId,
            systemState = stateJson,
            playerState = playerJson,
            createdAtUtc = createdAtUtc,
        ).also { save ->
            // Команды сохраняются отдельным файлом рядом с автосейвом:
            // их длина переменная, и смешивать её с фиксированной структурой
            // снапшота неудобно при отладке.
            if (commands.isNotEmpty()) {
                service.writeCommandLog(commands)
            }
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Восстановить состояние из автосейва.
     *
     * @return пара «состояние системы + состояние игрока» или `null`
     */
    fun restore(save: AutoSave): Pair<SystemState, PlayerState.Active?>? = try {
        val state = service.fromJson(save.systemState, SystemState::class.java)
        val player = if (save.playerState.isBlank() || save.playerState == "{}") {
            null
        } else {
            service.fromJson(save.playerState, PlayerState.Active::class.java)
        }
        state to player
    } catch (e: Exception) {
        null
    }
}
