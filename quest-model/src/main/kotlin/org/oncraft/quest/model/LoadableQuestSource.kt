package org.oncraft.quest.model

import org.oncraft.core.errors.Result

/**
 * TD-6c: QuestSource с загрузкой по имени файла.
 *
 * Раньше жил в :ui-cli/QuestCli.kt, что создавало цикл
 * :slices-content → :ui-cli. Перенесён в :quest-model —
 * Content зависит от Model, не от UI.
 */
interface LoadableQuestSource : QuestSource {
    suspend fun load(fileName: String): Result<Quest>
}
