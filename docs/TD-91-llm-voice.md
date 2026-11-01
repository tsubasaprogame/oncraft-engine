# TD-91: LLM Voice

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `VoiceProvider` — 0 вхождений; сознательно после кампании.

**Приоритет:** 🟢 (после кампании)
**Оценка:** интерфейс — 1 день. Реализация — 2-4 недели.

## Суть

Голос мира, не текст. Three roles: бортовой, нарратор, bark NPC.

## Решение

### VoiceProvider интерфейс

```kotlin
/**
 * Интерфейс для генерации голоса.
 * Template сейчас, LLM потом.
 */
interface VoiceProvider {
    /**
     * Сгенерировать голос для текста.
     * @return AudioClip или null (fallback на шаблоны)
     */
    fun synthesize(text: String, role: VoiceRole): AudioClip?
}

enum class VoiceRole {
    COCKPIT,      // бортовой ИИ
    NARRATOR,     // нарратор кампании
    BARK_NPC      // короткие реплики NPC
}
```

### Два уровня

```kotlin
/** Small — local, <200ms. Готовые клипы. */
class LocalVoiceProvider(
    private val audioCache: AudioCache
) : VoiceProvider {
    override fun synthesize(text: String, role: VoiceRole): AudioClip? {
        val key = "${role.name}_${text.hashCode()}"
        return audioCache.get(key)
    }
}

/** Big — cloud, LLM. 500-2000ms. */
class CloudVoiceProvider(
    private val llmClient: LlmClient,
    private val fallback: VoiceProvider
) : VoiceProvider {
    override fun synthesize(text: String, role: VoiceRole): AudioClip? {
        val result = llmClient.synthesize(text, role)
        if (result != null) return result
        // Fallback на шаблоны
        return fallback.synthesize(text, role)
    }
}
```

### LlmClient

```kotlin
class LlmClient(
    private val endpoint: String,
    private val apiKey: String,
    private val timeoutMs: Long = 2000
) {
    fun synthesize(text: String, role: VoiceRole): AudioClip? {
        val voiceConfig = when (role) {
            VoiceRole.COCKPIT -> VoiceConfig("ai_male_calm")
            VoiceRole.NARRATOR -> VoiceConfig("narrator_deep")
            VoiceRole.BARK_NPC -> VoiceConfig("npc_random")
        }

        return try {
            val response = httpClient.post("$endpoint/synthesize") {
                setBody(Json.encodeToJsonElement(SynthRequest(
                    text = text,
                    voice = voiceConfig,
                    timeoutMs = timeoutMs
                )))
            }
            AudioClip.fromBytes(response.bodyAsBytes())
        } catch (e: Exception) {
            null  // fallback
        }
    }
}
```

### VoiceEngine

```kotlin
class VoiceEngine(
    private val provider: VoiceProvider,
    private val audioPlayer: AudioPlayer
) {
    fun speak(text: String, role: VoiceRole) {
        val clip = provider.synthesize(text, role)
        clip?.let { audioPlayer.play(it) }
    }

    fun bark(npcId: String, context: BarkContext) {
        val text = BarkTextGenerator.generate(npcId, context)
        speak(text, VoiceRole.BARK_NPC)
    }
}
```

### BarkTextGenerator

```kotlin
object BarkTextGenerator {
    private val barksByRole = mapOf(
        "pirate" to listOf(
            "Fire at them!",
            "They're getting away!",
            "Reload!",
            "Shields down!",
            "Board them!"
        ),
        "trader" to listOf(
            "Business is business.",
            "Best prices in the sector.",
            "Watch out for pirates.",
            "Need supplies?"
        ),
        "patrol" to listOf(
            "Identify yourself.",
            "Hold position.",
            "Sector clear.",
            "Proceed to next checkpoint."
        )
    )

    fun generate(npcId: String, context: BarkContext): String {
        val faction = context.factionMap[npcId] ?: "generic"
        val options = barksByRole[faction] ?: barksByRole["generic"] ?: emptyList()
        return options.random()
    }
}
```

## Файлы

- `:voice-model/src/.../VoiceProvider.kt`
- `:voice-model/src/.../VoiceRole.kt`
- `:voice-engine/src/.../LocalVoiceProvider.kt`
- `:voice-engine/src/.../CloudVoiceProvider.kt`
- `:voice-engine/src/.../LlmClient.kt`
- `:voice-engine/src/.../VoiceEngine.kt`
- `:voice-engine/src/.../BarkTextGenerator.kt`
- `docs/TD-91-llm-voice.md`
