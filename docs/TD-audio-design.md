# TD-audio — Звук

> **Статус (ревизия 2026-11-01):** ЗАКРЫТ. JavaSound-реализация заменена модульным LWJGL OpenAL backend. Публичный фасад сохранён в `:audio-engine`, нативная реализация вынесена в `:audio-openal`.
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
AudioEngine.playLoopAt(key, soundId, position)
AudioEngine.setLoopPosition(key, position)
AudioEngine.stopLoopAt(key)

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

Глобальные циклы адресуются по `soundId`, а позиционные — по независимому `key`. Это позволяет нескольким кораблям использовать один `engine.wav` без совместного владения источником: `setLoopPosition` перемещает только указанный цикл, `stopLoopAt` останавливает только его. Глобальные и keyed-циклы не останавливают друг друга.

## Позиционный звук

`playAt()`, `playLoopAt()` и `startStream(id, position)` задают позицию источника; `setListener()` обновляет позицию и ориентацию слушателя. Обычные `play`, UI-звуки и музыка не имеют пространственного затухания. Реверберация, occlusion и HRTF-пресеты остаются вне объёма.

Звук не влияет на симуляцию и не пишется в `CommandLog`, поэтому не является частью детерминированного реплея. В LWJGL `SpatialAudioListener` обновляет listener из авторитетного `RenderSnapshot` до визуальной интерполяции. Камера и интерполированный кадр на listener не влияют; на планете и в facility прежнее состояние сохраняется.

`EngineAudioScene` озвучивает движущийся корабль игрока и не более семи ближайших движущихся NPC — всего до восьми engine-циклов. При равной дистанции выбор стабилен по ID. Позиции обновляются без перезапуска циклов; остановившиеся и вышедшие из выборки корабли, а также выход из космоса останавливают соответствующие источники.

`CombatAudioTimeline` запускает `laser.wav` в `shot.from`, `hit.wav` через восемь визуальных тиков в `shot.to` и один `explosion.wav` при подтверждённом переходе цели от положительного Hull HP к разрушению. Повторные и устаревшие snapshots не дублируют сигналы; выход из `SPACE` очищает ожидающие сигналы. Координаты берутся из авторитетного выстрела, а не из положения камеры.

`RenderModuleState.broken` отражает только нулевую прочность связанного `moduleInstanceId`; отсутствие инстанса или резолвера означает `broken=false`, а `enabled` остаётся независимым флагом. Значение `false` не сериализуется, поэтому обычные snapshots не увеличиваются. `BridgeMain` передаёт в `SnapshotMapper` тот же резолвер прочности игрока, который использует бой; `SessionSlices` не меняется.

`ModuleBreakAudioScene` запускает `module_break.wav` в авторитетной позиции корабля только при переходе `broken: false → true` для того же корабля, слота и модуля. Повторные snapshots не дублируют сигнал, stale sequence отбрасывается, первоначально сломанный или заменённый на сломанный модуль не создаёт выдуманное событие. После ремонта повторная поломка звучит снова; выход из `SPACE` очищает историю.

## Ассеты

Используются звуковые ID с префиксами `audio/ui/`, `audio/combat/`, `audio/planets/` и `audio/music/`. Отсутствующий или повреждённый файл даёт диагностику и безопасный silent fallback; игра продолжает работать. При bootstrap `AudioIdValidator` сканирует вложенные JSON и проверяет ID против `content/assets`: отсутствующий файл — ERROR, пустой каталог ресурсов — WARNING.

Для мирового пространственного звука сгенерированы mono PCM16 WAV 48 kHz: `laser.wav`, `hit.wav`, `explosion.wav`, `module_break.wav` и зацикленный `engine.wav`. Цикл двигателя имеет equal-power crossfade на стыке. Прежние версии сохранены с суффиксом `_old`; ранее существовавший `laser_old.wav` не перезаписывался. Техническая проверка WAV выполнена декодером; субъективное прослушивание этим не заменяется.

## Точки интеграции

1. UI click — `SoundButton` и существующие вызовы `AudioEngine`.
2. Engines — `EngineAudioScene` управляет keyed-циклами ближайших движущихся кораблей.
3. Combat — `CombatAudioTimeline` озвучивает очередь залпа и подтверждённые разрушения; урон и звук остаются разделены.
4. Planet ambient — существующий цикл при входе на экран планеты.
5. Music — основной музыкальный канал или плейлист при смене контекста.
6. Compose и LWJGL — `AudioLifecycle.run` устанавливает backend и гарантированно вызывает `AudioEngine.close()` в `finally`.

## Приёмка

- JVM-тесты `:audio-engine`, `:audio-openal` и `:render-lwjgl` прошли; аудиоустройство для них не требуется.
- Полный последовательный `test --continue` завершился `BUILD SUCCESSFUL`: 244 actionable tasks, без параллельного выполнения и без запуска игры.
- `:content-validator:test` и `:slices-registry:compileKotlin` прошли после подключения `AudioIdValidator`.
- Opt-in `:audio-openal:openAlSmoke` ранее завершился с `OPENAL_SMOKE_OK`: реальный device/context, эффекты, одновременные потоки, плейлист и позиционный вызов. После добавления мировых сцен native smoke повторно не запускался.
- JavaSound и `mp3spi` отсутствуют в аудиомодулях и обеих точках входа.
- Пять новых WAV технически проверены декодером. Субъективное прослушивание и запуск игровой сцены в этой проверке не выполнялись.

## Вне объёма текущей версии

- JavaSound fallback и отдельная утилита перекодирования файлов.
- Форматы помимо WAV, MP3, OGG и FLAC.
- Реверберация, occlusion, HRTF-пресеты и звуковые зоны.
- Автоматическая пространственная разметка всех существующих эффектов.
- Нативная упаковка помимо текущей Windows-конфигурации.
