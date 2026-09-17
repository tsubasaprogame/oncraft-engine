package org.oncraft.app.ai

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestGenerator

/**
 * StubQuestGenerator — заглушка для QuestGenerator.
 *
 * TODO: Заменить на реальную реализацию при подключении ИИ.
 * Возможные варианты:
 *   - OpenAI API (kotlinx-serialization + ktor-client)
 *   - Ollama (локальная модель через HTTP)
 *   - DJL / ONNX Runtime (локальные модели)
 *   - Любой другой AI-бэкенд — без переписывания :engine,
 *     так как QuestGenerator — это абстракция.
 */
class StubQuestGenerator : QuestGenerator {
    override val id: String = "stub"

    override suspend fun generate(prompt: String): Result<Quest> =
        Result.Failure(
            OnCraftError.EngineError(
                "QuestGenerator not implemented yet. Prompt: $prompt"
            )
        )
}
