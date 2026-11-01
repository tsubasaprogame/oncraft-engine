package org.oncraft.save.model.stubs

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Настройки голоса корабля. Заглушка — будет использоваться
 * при интеграции TTS (Piper/Silero).
 */
data class ShipVoiceSettings @JsonCreator constructor(
    @JsonProperty("voiceId") val voiceId: String = "default",
    @JsonProperty("pitch") val pitch: Double = 1.0,
    @JsonProperty("speed") val speed: Double = 1.0,
    @JsonProperty("personality") val personality: String = "neutral",
    @JsonProperty("enabled") val enabled: Boolean = true,
    @JsonProperty("volume") val volume: Double = 0.8
)
