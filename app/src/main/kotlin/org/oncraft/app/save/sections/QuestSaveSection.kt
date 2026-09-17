package org.oncraft.app.save.sections

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.quest.model.QuestEngineAPI
import org.oncraft.quest.model.QuestState
import org.oncraft.save.model.SaveSection

/**
 * Адаптер: QuestEngine -> SaveSection.
 *
 * currentQuestId — id текущего квеста (нужен для load, чтобы
 * загрузить .qm файл заново).
 *
 * Если квест не запущен, state = null, questId = null.
 */
class QuestSaveSection(
    private val engine: QuestEngineAPI,
    private val currentQuestId: () -> String?
) : SaveSection {

    override val sectionId: String = "quest"
    override val sectionVersion: Int = 1

    override fun serialize(): Any {
        val questId = currentQuestId()
        val state: QuestState? = if (questId != null) {
            when (val r = runBlocking { engine.current() }) {
                is Result.Success -> r.value
                is Result.Failure -> null
            }
        } else null

        return QuestSectionData(questId = questId, state = state)
    }
}

data class QuestSectionData(
    val questId: String?,
    val state: QuestState?
)
