package org.oncraft.audio.openal

import kotlin.test.Test
import kotlin.test.assertEquals
import org.oncraft.audio.AudioVolumes

class AudioGainTest {
    @Test
    fun `category and stream gain are multiplied and clamped`() {
        val volumes = AudioVolumes(master = 0.5f, ui = 0.4f)

        assertEquals(0.1f, AudioGain.effectiveGain("audio/ui/click.wav", volumes, 0.5f), 1e-6f)
        assertEquals(1f, AudioGain.effectiveGain("other", volumes.copy(master = 2f), 2f))
        assertEquals(0f, AudioGain.effectiveGain("other", volumes, -1f))
    }

    @Test
    fun `all existing prefixes select their category`() {
        val volumes = AudioVolumes(
            master = 1f,
            musicSpace = 0.1f,
            musicPlanet = 0.2f,
            ui = 0.3f,
            combat = 0.4f,
        )

        assertEquals(0.3f, AudioGain.categoryVolume("audio/ui/click.wav", volumes))
        assertEquals(0.4f, AudioGain.categoryVolume("audio/combat/laser.wav", volumes))
        assertEquals(0.1f, AudioGain.categoryVolume("audio/music/theme.ogg", volumes))
        assertEquals(0.2f, AudioGain.categoryVolume("audio/planets/home.ogg", volumes))
        assertEquals(1f, AudioGain.categoryVolume("audio/misc/other.wav", volumes))
    }

    @Test
    fun `stream multipliers are independent`() {
        val volumes = AudioVolumes(master = 0.8f, combat = 0.5f)

        assertEquals(0.2f, AudioGain.effectiveGain("audio/combat/engine.ogg", volumes, 0.5f), 1e-6f)
        assertEquals(0.4f, AudioGain.effectiveGain("audio/combat/engine.ogg", volumes, 1f), 1e-6f)
    }
}
