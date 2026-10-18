# TD-audio — Звук

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `AudioEngine` есть, используется в `QuestActivityScreen` и `SoundButton`.

## Философия
Sound = feedback + atmosphere. Не «вау-саундтрек», а поддержка действий игрока.

## Форматы
| Тип | Формат | API | Память |
|---|---|---|---|
| Эффект | WAV | Clip (cached) | малый буфер |
| Музыка | MP3 | SourceDataLine (streaming) | стрим |

## Категории
- `ui` — click.wav
- `combat` — laser.wav, hit.wav, shield_down.wav, explosion.wav
- `planets` — ambient (loop)
- `music` — 1-2 трека, MP3

## API (:audio-engine)
    object AudioEngine {
        fun play(id: String)
        fun playMusic(id: String)
        fun stopMusic()
        fun playLoop(id: String): LoopHandle
        fun stopLoop(handle: LoopHandle)
        var masterVolume: Float   // 0..1, default 0.7
    }

## Ассеты
    content/assets/audio/ui/*.wav
    content/assets/audio/combat/*.wav
    content/assets/audio/planets/*.wav
    content/assets/audio/music/*.mp3

Fallback: файла нет → silent (как со спрайтами).

## Точки интеграции
1. UI click — глобальный listener на Button (SoundButton-обёртка).
2. Combat shot — game loop, при росте combatShots.
3. Planet ambient — LaunchedEffect в PlanetScreen.
4. Music — LaunchedEffect при смене screen.

## Порядок (3 коммита)
1. Модуль :audio-engine + WAV-эффекты.
2. MP3-backend + музыка.
3. Ambient + UI-звуки везде.
