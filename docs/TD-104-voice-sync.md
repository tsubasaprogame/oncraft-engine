# TD-104: Синхронизация LLM Voice

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — зависит от TD-91 и TD-103 (оба не начаты).

**Приоритет:** 🔴 (после TD-91 + TD-103)
**Оценка:** 1-2 недели

## Суть

Хост генерирует, клиенты получают готовый текст.

LLM не детерминирован — все клиенты должны видеть одинаковый результат.

## Решение

### NetworkVoiceMessage

```kotlin
/**
 * Сетевое сообщение для голоса.
 * Хост генерирует → рассылает клиентам готовый результат.
 */
sealed interface NetworkVoiceMessage {
    /** Запрос голоса от хоста. */
    data class VoiceRequest(
        val text: String,
        val role: VoiceRole,
        val requestId: String
    ) : NetworkVoiceMessage

    /** Результат голоса (от хоста к клиентам). */
    data class VoiceResult(
        val requestId: String,
        val text: String,
        val audioBase64: String? = null,  // null = fallback
        val provider: String  // "llm" или "local"
    ) : NetworkVoiceMessage
}
```

### NetworkVoiceProvider

```kotlin
/**
 * Сетевой провайдер голоса.
 * Хост: генерирует через LLM, рассылает клиентам.
 * Клиент: получает результат от хоста, воспроизводит.
 */
class NetworkVoiceProvider(
    private val role: NetRole,  // HOST или CLIENT
    private val network: NetEngine,
    private val localProvider: VoiceProvider,
    private val llmProvider: VoiceProvider?
) : VoiceProvider {
    override fun synthesize(text: String, role: VoiceRole): AudioClip? {
        return when (role) {
            NetRole.HOST -> synthesizeAsHost(text, role)
            NetRole.CLIENT -> synthesizeAsClient(text, role)
        }
    }

    private fun synthesizeAsHost(text: String, role: VoiceRole): AudioClip? {
        val requestId = "voice_${UUID.randomUUID()}"

        // Попытаться через LLM
        val result = llmProvider?.synthesize(text, role)
            ?: localProvider.synthesize(text, role)

        // Рассылка всем клиентам
        network.broadcast(NetworkVoiceMessage.VoiceResult(
            requestId = requestId,
            text = text,
            audioBase64 = result?.toBase64(),
            provider = if (llmProvider != null) "llm" else "local"
        ))

        return result
    }

    private fun synthesizeAsClient(text: String, role: VoiceRole): AudioClip? {
        // Ждать результат от хоста
        return network.waitForVoiceResult(text)
    }
}

enum class NetRole {
    HOST, CLIENT
}
```

### VoiceSyncService

```kotlin
/**
 * Сервис синхронизации голоса.
 * Отслеживает запросы и результаты.
 */
class VoiceSyncService(
    private val pendingRequests: MutableMap<String, PendingVoiceRequest> = mutableMapOf(),
    private val network: NetEngine
) {
    /**
     * Обработка запроса голоса на хосте.
     */
    fun onVoiceRequest(request: NetworkVoiceMessage.VoiceRequest) {
        pendingRequests[request.requestId] = PendingVoiceRequest(
            text = request.text,
            role = request.role,
            requestedAt = Instant.now()
        )

        // Генерация
        val audio = llmProvider?.synthesize(request.text, request.role)
            ?: localProvider.synthesize(request.text, request.role)

        // Рассылка результата
        network.broadcast(NetworkVoiceMessage.VoiceResult(
            requestId = request.requestId,
            text = request.text,
            audioBase64 = audio?.toBase64(),
            provider = if (llmProvider != null) "llm" else "local"
        ))

        // Удалить из pending
        pendingRequests.remove(request.requestId)
    }

    /**
     * Ожидание результата на клиенте.
     */
    fun waitForResult(requestId: String, timeoutMs: Long = 5000): AudioClip? {
        val start = Instant.now()
        while (Instant.now().toEpochMilli() - start.toEpochMilli() < timeoutMs) {
            val result = pendingRequests[requestId]
            if (result != null && result.audio != null) {
                return result.audio
            }
            Thread.sleep(50)
        }
        return null  // timeout
    }

    data class PendingVoiceRequest(
        val text: String,
        val role: VoiceRole,
        val requestedAt: Instant,
        var audio: AudioClip? = null
    )
}
```

### Determinism guarantee

```kotlin
/**
 * Гарантия детерминизма:
 * 1. Хост всегда генерирует первый.
 * 2. Клиенты получают готовый результат (не генерируют свой).
 * 3. Если LLM недоступен — fallback на localProvider (детерминированный).
 * 4. audioBase64 одинаков для всех клиентов.
 */
object VoiceDeterminism {
    /**
     * Приоритет провайдеров:
     * 1. LLM (хост)
     * 2. Local (fallback, детерминированный)
     *
     * Клиенты НИКОГДА не вызывают LLM напрямую.
     */
    fun getProvider(role: NetRole, llmAvailable: Boolean): VoiceProvider {
        return when {
            role == NetRole.HOST && llmAvailable -> NetworkVoiceProvider(role, network, localProvider, llmProvider)
            role == NetRole.HOST -> NetworkVoiceProvider(role, network, localProvider, null)
            else -> NetworkVoiceProvider(role, network, localProvider, null)
        }
    }
}
```

## Файлы

- `:voice-model/src/.../NetworkVoiceMessage.kt`
- `:voice-engine/src/.../NetworkVoiceProvider.kt`
- `:voice-engine/src/.../VoiceSyncService.kt`
- `:voice-engine/src/.../VoiceDeterminism.kt`
- `docs/TD-104-voice-sync.md`
