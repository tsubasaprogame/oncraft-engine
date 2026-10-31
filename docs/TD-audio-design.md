# TD-audio — Звук

> **Статус (ревизия 2026-10-31):** ЗАКРЫТ. JavaSound-реализация заменена модульным LWJGL OpenAL backend. Публичный фасад сохранён в `:audio-engine`, нативная реализация вынесена в `:audio-openal`.
>
> Актуальная спецификация: `superpowers/specs/2026-10-31-openal-audio-backend-design.md`. План: `superpowers/plans/2026-10-31-openal-audio-backend.md`.

## Философия

Sound = feedback + atmosphere. Звук поддерживает действия игрока и пространство сцены, но не блокирует UI, render thread или игровую симуляцию. Ошибка аудиоустройства или отдельного файла не должна ронять игру.

## Архитектура

```text
:ui-desktop ───────┐
                   ├──> :audio-openal ──> :audio-engine ──> :core
:render-lwjgl ─────┘             │
                                 └──> LWJGL OpenAL/stb + JLayer + jFLAC
```

- `:audio-engine` — публичный API и контракт без нативных зависимостей.
- `:audio-openal` — единственная production-реализация на OpenAL.
- `:ui-desktop` и `:render-lwjgl` вызывают `OpenAlBootstrap.install()` только в своих точках входа.
- Доменные модули используют `AudioEngine` и не импортируют OpenAL.
- До установки реализации или при ошибке инициализации безопасно работает `NoopAudioBackend`. JavaSound fallback нет.

## Потоки и ресурсы

Один daemon-поток `oncraft-openal` владеет OpenAL device/context и выполняет все AL-вызовы. Compose, LWJGL и настройки отправляют неизменяемые команды в потокобезопасную очередь; прямые вызовы OpenAL из UI или render thread запрещены.

- Очередь ограничена 1024 командами: при переполнении новая обычная команда отбрасывается с rate-limited диагностикой. `Close` вытесняет старейшую команду, чтобы завершение не потерялось.
- Общий пул: 32 source.
- Один звуковой ID: не более шести коротких источников.
- Музыка, циклы и независимые потоки не вытесняются короткими эффектами.
- Каждый поток использует четыре OpenAL buffers; активные потоки обслуживаются round-robin.
- PCM/OpenAL buffer cache — LRU на 64 ID. Автоматически вытесняются только неиспользуемые buffers; активные защищены, поэтому лимит может временно превышаться.
- `AudioEngine.close()` и повторная установка backend освобождают прежние ресурсы. Повторный `close()` безопасен. Обе точки входа обёрнуты в `AudioLifecycle.run`, который вызывает `close()` в `finally` при обычном и аварийном выходе.

## Форматы и воспроизведение

| Тип | Форматы | Поведение | Память |
|---|---|---|---|
| Короткий эффект | WAV, MP3, OGG, FLAC | Полное PCM-декодирование при первом использовании, затем cached buffer | Кэш неиспользуемых buffers можно очистить |
| Цикл | WAV, MP3, OGG, FLAC | Cached buffer + looping source; повторный `playLoop(id)` не дублирует цикл | Один buffer на ID |
| Музыка / независимый поток | WAV, MP3, OGG, FLAC | Потоковое PCM-декодирование порциями | Четыре buffers на поток |

WAV декодируется собственным PCM-декодером, MP3 — JLayer, OGG — stb_vorbis, FLAC — jFLAC. Исходные файлы не перекодируются и не изменяются. JavaSound и `mp3spi` не используются.

## Категории и громкость

Категория определяется по префиксу звукового ID:

- `audio/ui/` — `uiVolume`;
- `audio/combat/` — `combatVolume`;
- `audio/music/` — `musicSpaceVolume`;
- `audio/planets/` — `musicPlanetVolume`;
- прочие ID — коэффициент `1`.

Эффективная громкость: `masterVolume × categoryVolume × streamVolume`, ограниченная `0..1`. Для коротких эффектов и циклов `streamVolume = 1`. `applyVolumesLive()` обновляет активные источники; `setStreamVolume()` меняет только указанный поток.

## API (:audio-engine)

```kotlin
AudioEngine.play(id)
AudioEngine.playAt(id, position)
AudioEngine.setListener(position, forward, up)

AudioEngine.playMusic(id)
AudioEngine.stopMusic()
AudioEngine.isMusicPlaying()

AudioEngine.playLoop(id)
AudioEngine.stopLoop(id)
AudioEngine.stopAllLoops()

val handle = AudioEngine.startStream(id, position?)
AudioEngine.pauseStream(handle)
AudioEngine.resumeStream(handle)
AudioEngine.stopStream(handle)
AudioEngine.setStreamVolume(handle, volume)

AudioEngine.playPlaylist(ids, PlaylistMode.SEQUENTIAL, repeat, seed)
AudioEngine.playPlaylist(ids, PlaylistMode.SHUFFLE, repeat, seed)
AudioEngine.nextTrack()
AudioEngine.previousTrack()
AudioEngine.stopPlaylist()

AudioEngine.applyVolumesLive()
AudioEngine.clearCache()
AudioEngine.close()
```

`AudioStreamHandle` не раскрывает OpenAL source. Handles закрытого backend безопасно игнорируются. Основной музыкальный канал независим от остальных потоков: смена или остановка плейлиста их не прерывает. Битый трек пропускается с диагностикой.

## Позиционный звук

`playAt()` и `startStream(id, position)` задают позицию источника; `setListener()` обновляет позицию и ориентацию слушателя. Обычные `play`, UI-звуки и музыка не имеют пространственного затухания. Реверберация, occlusion, HRTF-пресеты и автоматическая привязка всех игровых событий к координатам пока вне объёма.

Звук не влияет на симуляцию и не пишется в `CommandLog`, поэтому не является частью детерминированного реплея. В LWJGL `SpatialAudioListener` обновляет позицию и ориентацию listener из авторитетного `RenderSnapshot` до визуальной интерполяции. Камера и интерполированный кадр на listener не влияют; на планете и в facility прежнее состояние сохраняется.

## Ассеты

Используются существующие звуковые ID с префиксами `audio/ui/`, `audio/combat/`, `audio/planets/` и `audio/music/`. Отсутствующий или повреждённый файл даёт диагностику и безопасный silent fallback; игра продолжает работать. При bootstrap `AudioIdValidator` сканирует вложенные JSON и проверяет ID против `content/assets`: отсутствующий файл — ERROR, пустой каталог ресурсов — WARNING.

## Точки интеграции

1. UI click — `SoundButton` и существующие вызовы `AudioEngine`.
2. Combat shot — воспроизведение очереди залпа; урон и звук остаются разделены.
3. Planet ambient — существующий цикл при входе на экран планеты.
4. Music — основной музыкальный канал или плейлист при смене контекста.
5. Compose и LWJGL — `AudioLifecycle.run` устанавливает backend и гарантированно вызывает `AudioEngine.close()` в `finally`.

## Приёмка

- 5 JVM-тестов `:audio-engine` и 32 JVM-теста `:audio-openal` прошли; аудиоустройство для них не требуется.
- `:content-validator:test` и `:slices-registry:compileKotlin` прошли после подключения `AudioIdValidator`.
- `:ui-desktop:compileKotlin` и `:render-lwjgl:compileKotlin` прошли.
- Opt-in `:audio-openal:openAlSmoke` завершился с `OPENAL_SMOKE_OK`: реальный device/context, эффекты, одновременные потоки, плейлист и позиционный вызов.
- JavaSound и `mp3spi` отсутствуют в аудиомодулях и обеих точках входа.
- Полный многомодульный parallel build специально не запускался: проверка выполнялась точечно и последовательно, чтобы не мешать параллельной работе над проектом.

## Вне объёма текущей версии

- JavaSound fallback и отдельная утилита перекодирования файлов.
- Форматы помимо WAV, MP3, OGG и FLAC.
- Реверберация, occlusion, HRTF-пресеты и звуковые зоны.
- Автоматическая пространственная разметка всех существующих эффектов.
- Нативная упаковка помимо текущей Windows-конфигурации.
