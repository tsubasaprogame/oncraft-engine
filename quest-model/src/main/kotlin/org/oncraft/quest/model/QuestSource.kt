package org.oncraft.quest.model

import org.oncraft.core.errors.Result

interface QuestSource {
    val id: String
    suspend fun load(): Result<Quest>
}
