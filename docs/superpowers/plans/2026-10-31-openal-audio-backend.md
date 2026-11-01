# OpenAL Audio Backend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Полностью заменить JavaSound на модульный LWJGL OpenAL backend с WAV/MP3/OGG/FLAC, короткими эффектами, циклами, независимыми потоками, плейлистами и 3D API.

**Architecture:** `:audio-engine` остаётся публичным фасадом и контрактом без нативных зависимостей. Новый `:audio-openal` выполняет все OpenAL-вызовы на одном daemon-потоке; чистые декодеры, пул источников, scheduler и playlist тестируются отдельно. Compose и LWJGL подключают backend только в точках входа.

**Tech Stack:** Kotlin 2.1.20, Java 17, JUnit 5, LWJGL 3.3.6 OpenAL/stb, JLayer 1.0.1, jFLAC 1.5.2, Gradle Kotlin DSL.

## Global Constraints

- JavaSound и `javax.sound.sampled` не используются ни для воспроизведения, ни для декодирования.
- JavaSound fallback не добавляется; при ошибке инициализации используется `NoopAudioBackend`.
- WAV, MP3, OGG и FLAC декодируются в PCM во время воспроизведения; исходные ассеты не изменяются.
- Все OpenAL-вызовы выполняются только на одном daemon audio thread.
- Общий пул: 32 источника; один sound ID: не более 6 коротких источников.
- Музыка, независимые потоки и циклы не вытесняются короткими эффектами.
- Потоковый источник имеет 4 OpenAL buffers; scheduler обслуживает потоки по round-robin.
- Проверки запускаются точечно и последовательно: `--no-daemon -Dorg.gradle.parallel=false`.
- Полный многомодульный build/test не запускается; пользовательские процессы не завершаются.
- Не изменять не связанные со звуком файлы, включая текущие изменения в `render-bridge`.

## File Structure

- `audio-engine/.../AudioTypes.kt` — публичные value-объекты, handles, playlist enums и volumes.
- `audio-engine/.../AudioBackend.kt` — единый backend contract.
- `audio-engine/.../AudioEngine.kt` — thread-safe фасад с сохранением старого API.
- `audio-openal/.../decode/` — PCM contract и четыре декодера.
- `audio-openal/.../SourcePool.kt` — чистая логика выделения и вытеснения источников.
- `audio-openal/.../PlaylistController.kt` — чистая последовательность треков.
- `audio-openal/.../StreamScheduler.kt` — чистый round-robin scheduler.
- `audio-openal/.../OpenAlContext.kt` — device/context lifecycle.
- `audio-openal/.../OpenAlStream.kt` — один streaming source и его buffers.
- `audio-openal/.../OpenAlBackend.kt` — команды, кэш, эффекты, циклы и потоки.
- `audio-openal/.../OpenAlBootstrap.kt` — fail-safe установка в `AudioEngine`.
- `audio-openal/.../OpenAlSmoke.kt` — opt-in native smoke.

---

### Task 1: Публичный контракт и совместимый фасад

**Files:**
- Create: `audio-engine/src/main/kotlin/org/oncraft/audio/AudioTypes.kt`
- Create: `audio-engine/src/main/kotlin/org/oncraft/audio/AudioBackend.kt`
- Modify: `audio-engine/src/main/kotlin/org/oncraft/audio/AudioEngine.kt`
- Modify: `audio-engine/build.gradle.kts`
- Test: `audio-engine/src/test/kotlin/org/oncraft/audio/AudioEngineTest.kt`

**Interfaces:**
- Consumes: существующие вызовы `AudioEngine` из `app` и `ui-desktop`.
- Produces: `AudioBackend`, `AudioPosition`, `AudioStreamHandle`, `PlaylistMode`, `AudioVolumes`; все последующие задачи используют только эти типы.

- [ ] **Step 1: Написать падающие тесты фасада**

```kotlin
package org.oncraft.audio

import kotlin.test.*

class AudioEngineTest {
    @Test fun `existing api delegates and install preserves volumes`() {
        val fake = FakeAudioBackend()
        AudioEngine.masterVolume = 0.4f
        AudioEngine.uiVolume = 0.5f
        AudioEngine.install(fake)
        AudioEngine.play("audio/ui/click.wav")
        AudioEngine.playAt("audio/combat/laser.wav", AudioPosition(1f, 2f, 3f))

        assertEquals("audio/ui/click.wav", fake.played.single())
        assertEquals(AudioPosition(1f, 2f, 3f), fake.lastPosition)
        assertEquals(0.4f, fake.volumes.master)
        assertEquals(0.5f, fake.volumes.ui)
    }

    @Test fun `invalid handles and empty playlist are safe`() {
        val fake = FakeAudioBackend()
        AudioEngine.install(fake)
        AudioEngine.playPlaylist(emptyList(), PlaylistMode.SEQUENTIAL, false, 1L)
        AudioEngine.stopStream(AudioStreamHandle.INVALID)

        assertEquals(0, fake.playlistCalls)
        assertFalse(AudioEngine.isStreamPlaying(AudioStreamHandle.INVALID))
    }

    @AfterTest fun cleanup() = AudioEngine.close()
}
```

Добавить `FakeAudioBackend` в тот же test file как реализацию всех методов интерфейса, записывающую вызовы и возвращающую `AudioStreamHandle(1)` из `startStream`.

- [ ] **Step 2: Запустить тест и подтвердить отсутствие нового контракта**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-engine:test --tests "org.oncraft.audio.AudioEngineTest"`

Expected: FAIL — `AudioPosition`, `AudioBackend` и новые методы ещё не существуют.

- [ ] **Step 3: Реализовать публичные типы и backend contract**

`AudioTypes.kt`:

```kotlin
package org.oncraft.audio

data class AudioPosition(val x: Float, val y: Float, val z: Float) {
    companion object { val ZERO = AudioPosition(0f, 0f, 0f) }
}

data class AudioStreamHandle internal constructor(val id: Long) {
    companion object {
        val INVALID = AudioStreamHandle(0L)
        /** Фабрика для backend-модулей; не раскрывает OpenAL source ID. */
        fun of(id: Long): AudioStreamHandle {
            require(id > 0) { "Stream handle ID must be positive" }
            return AudioStreamHandle(id)
        }
    }
}

enum class PlaylistMode { SEQUENTIAL, SHUFFLE }

data class AudioVolumes(
    val master: Float = 0.7f,
    val musicSpace: Float = 0.6f,
    val musicPlanet: Float = 0.6f,
    val ui: Float = 0.8f,
    val combat: Float = 0.8f,
)
```

`AudioBackend.kt` должен объявить интерфейс со старыми методами и следующими новыми сигнатурами:

```kotlin
interface AudioBackend : AutoCloseable {
    fun play(id: String)
    fun playAt(id: String, position: AudioPosition)
    fun setListener(position: AudioPosition, forward: AudioPosition, up: AudioPosition)
    fun playMusic(id: String)
    fun stopMusic()
    fun isMusicPlaying(): Boolean
    fun playLoop(id: String)
    fun stopLoop(id: String)
    fun stopAllLoops()
    fun startStream(id: String, position: AudioPosition?): AudioStreamHandle
    fun pauseStream(handle: AudioStreamHandle)
    fun resumeStream(handle: AudioStreamHandle)
    fun stopStream(handle: AudioStreamHandle)
    fun isStreamPlaying(handle: AudioStreamHandle): Boolean
    fun setStreamVolume(handle: AudioStreamHandle, volume: Float)
    fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long)
    fun nextTrack()
    fun previousTrack()
    fun stopPlaylist()
    fun applyVolumes(volumes: AudioVolumes)
    fun clearCache()
    override fun close()
}
```

Добавить `NoopAudioBackend`: все Unit-методы пустые, boolean-методы возвращают false, `startStream` возвращает `INVALID`.

- [ ] **Step 4: Переписать `AudioEngine` как thread-safe фасад**

Хранить `@Volatile private var backend: AudioBackend = NoopAudioBackend` и `@Volatile private var volumes = AudioVolumes()`. Старые пять свойств используют custom getter/setter; синхронизированный setter атомарно обновляет immutable `AudioVolumes` и вызывает `backend.applyVolumes`, чтобы параллельные изменения разных категорий не терялись. Все старые методы только делегируют; `applyVolumesLive()` повторно применяет сохранённый snapshot.

```kotlin
@Synchronized
fun install(next: AudioBackend) {
    val previous = backend
    backend = NoopAudioBackend
    previous.close()
    backend = next
    next.applyVolumes(volumes)
}

@Synchronized
fun close() {
    val previous = backend
    backend = NoopAudioBackend
    previous.close()
}

fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long) {
    if (ids.isEmpty()) return
    backend.playPlaylist(ids.toList(), mode, repeat, seed)
}
```

Удалить `javax.sound.sampled`, пулы `Clip`, `SourceDataLine` и `mp3spi` из `audio-engine/build.gradle.kts`. Добавить `testImplementation(libs.kotlin.test)`, JUnit BOM и JUnit Jupiter по образцу других модулей.

- [ ] **Step 5: Запустить тесты и закоммитить контракт**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-engine:test`

Expected: PASS, JavaSound imports отсутствуют.

```bash
git add audio-engine
 git commit -m "refactor: expose backend-neutral audio engine"
```

---

### Task 2: Модуль `:audio-openal` и потоковые декодеры

**Files:**
- Modify: `settings.gradle.kts`
- Modify: `gradle/libs.versions.toml`
- Create: `audio-openal/build.gradle.kts`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/decode/PcmDecoder.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/decode/WavDecoder.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/decode/Mp3Decoder.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/decode/OggDecoder.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/decode/FlacDecoder.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/decode/DecoderFactory.kt`
- Test: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/decode/DecoderTest.kt`
- Test fixtures: `audio-openal/src/test/resources/audio/`

**Interfaces:**
- Consumes: ничего из OpenAL runtime; декодеры не зависят от device/context.
- Produces: `PcmFormat`, `PcmDecoder.read(maxBytes)`, `DecoderFactory.open(File)`.

- [ ] **Step 1: Подключить модуль и зависимости**

В `settings.gradle.kts` добавить `include(":audio-openal")`. В version catalog добавить:

```toml
lwjgl-openal = { module = "org.lwjgl:lwjgl-openal", version.ref = "lwjgl" }
lwjgl-stb = { module = "org.lwjgl:lwjgl-stb", version.ref = "lwjgl" }
jlayer = { module = "javazoom:jlayer:1.0.1" }
jflac-codec = { module = "org.jflac:jflac-codec:1.5.2" }
```

`audio-openal/build.gradle.kts` использует `alias(libs.plugins.kotlin.jvm)`, `api(project(":audio-engine"))`, LWJGL core/OpenAL/stb, JLayer, jFLAC, Windows natives core/OpenAL/stb и стандартные test dependencies.

- [ ] **Step 2: Добавить лицензированные test fixtures и падающий тест**

```bash
mkdir -p audio-openal/src/test/resources/audio
curl -L "https://raw.githubusercontent.com/ArtskydJ/test-audio/master/audio/30047__corsica-s__drippy.flac" -o audio-openal/src/test/resources/audio/sample.flac
curl -L "https://raw.githubusercontent.com/ArtskydJ/test-audio/master/audio/50775__smcameron__drips2.ogg" -o audio-openal/src/test/resources/audio/sample.ogg
curl -L "https://raw.githubusercontent.com/ArtskydJ/test-audio/master/LICENSE" -o audio-openal/src/test/resources/audio/LICENSE.test-audio
```

Тест открывает OGG/FLAC из resources, реальные `../content/assets/audio/ui/Bubble_Paff.mp3` и `click.wav`, затем читает порции по 4096 байт до EOF. Дополнительные WAV-тесты создают во временной папке минимальные RIFF-файлы mono/stereo для 8/16-bit PCM, проверяют преобразование 8-bit unsigned в PCM16 и отклоняют усечённый header, неизвестный encoding и нечётное число байт PCM16:

```kotlin
private fun assertDecodes(decoder: PcmDecoder) {
    decoder.use {
        assertTrue(it.format.sampleRate > 0)
        assertTrue(it.format.channels in 1..2)
        val first = it.read(4096)
        assertNotNull(first)
        assertTrue(first.isNotEmpty())
        assertEquals(0, first.size % 2)
        while (it.read(4096) != null) { /* consume stream */ }
    }
}
```

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*DecoderTest"`

Expected: FAIL — декодеры отсутствуют.

- [ ] **Step 3: Реализовать общий PCM contract и WAV**

```kotlin
data class PcmFormat(val sampleRate: Int, val channels: Int, val bitsPerSample: Int = 16)

interface PcmDecoder : AutoCloseable {
    val format: PcmFormat
    /** Signed 16-bit little-endian interleaved PCM; null means EOF. */
    fun read(maxBytes: Int): ByteArray?
    override fun close()
}
```

`DecoderFactory.open(file)` выбирает декодер по lowercase extension и выбрасывает `IOException` для неизвестного формата. `WavDecoder` читает RIFF chunks `fmt ` и `data`, принимает PCM mono/stereo 8/16-bit, пропускает неизвестные chunks с учётом padding byte. 8-bit unsigned PCM преобразуется в signed 16-bit little-endian; 16-bit копируется порциями без загрузки всего файла.

- [ ] **Step 4: Реализовать MP3, OGG и FLAC порционно**

- `Mp3Decoder`: `Bitstream`, `Decoder`, `SampleBuffer`; читает frame за frame и накапливает signed 16-bit PCM до `maxBytes`. Формат берёт из `SampleBuffer.sampleFrequency` и `SampleBuffer.channels`.
- `OggDecoder`: `stb_vorbis_open_filename`, `stb_vorbis_get_info`, `stb_vorbis_get_samples_short_interleaved`; ShortBuffer ограничивается по `maxBytes / 2`, decoder закрывается через `stb_vorbis_close`.
- `FlacDecoder`: `FLACDecoder(input)`, `readStreamInfo`, `readNextFrame`, `decodeFrame`; использует `frame.header` и `ByteData`. PCM 16-bit копируется, 24-bit downshift преобразуется в signed 16-bit. `close` закрывает исходный `InputStream`.

Ни один декодер не использует `AudioSystem`, `AudioInputStream` или другие классы `javax.sound.sampled`.

- [ ] **Step 5: Запустить декодерные тесты и закоммитить**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*DecoderTest"`

Expected: PASS для всех четырёх форматов, чтение завершается EOF, `close` идемпотентен.

```bash
git add settings.gradle.kts gradle/libs.versions.toml audio-openal
 git commit -m "feat: add streaming audio decoders"
```

---

### Task 3: Пул источников и вычисление громкости

**Files:**
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/SourcePool.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/AudioGain.kt`
- Test: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/SourcePoolTest.kt`
- Test: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/AudioGainTest.kt`

**Interfaces:**
- Consumes: `AudioVolumes` из `:audio-engine` и реальные OpenAL source IDs от backend.
- Produces: `SourcePool.acquire/release/active`, `AudioGain.effectiveGain`; никаких OpenAL-вызовов внутри этих классов.

- [ ] **Step 1: Написать падающие тесты лимитов и вытеснения**

Покрыть `SourcePoolTest` следующими сценариями:

```kotlin
@Test fun `seventh short sound evicts oldest source with same id`() {
    val pool = SourcePool(capacity = 32, perShortIdLimit = 6)
    val acquired = (1..6).map {
        pool.acquire("audio/ui/click.wav", SourceKind.SHORT, sourceId = it).acquired()
    }

    val result = pool.acquire("audio/ui/click.wav", SourceKind.SHORT, sourceId = 7).acquired()

    assertEquals(acquired.first().lease.key, result.evicted?.key)
    assertEquals(6, pool.active().count { it.soundId == "audio/ui/click.wav" })
}

@Test fun `short effects never evict music loops or streams`() {
    val pool = SourcePool(capacity = 4, perShortIdLimit = 6)
    pool.acquire("music", SourceKind.MUSIC, 1).acquired()
    pool.acquire("loop", SourceKind.LOOP, 2).acquired()
    pool.acquire("stream-a", SourceKind.STREAM, 3).acquired()
    pool.acquire("stream-b", SourceKind.STREAM, 4).acquired()

    assertIs<AcquireResult.Rejected>(pool.acquire("effect", SourceKind.SHORT, 5))
    assertEquals(setOf(1, 2, 3, 4), pool.active().map { it.sourceId }.toSet())
}
```

Добавить в test file helper `AcquireResult.acquired()`, который приводит успешный результат к `AcquireResult.Acquired` и failing assertion на `Rejected`. Добавить тесты: при заполненном 32 короткими эффектами пуле вытесняется самый старый `SHORT`; запрос `LOOP` при полном пуле также вытесняет только старый `SHORT`; `release` с неизвестным key безопасен; после `release` освободившийся слот можно занять.

- [ ] **Step 2: Запустить тесты и подтвердить FAIL**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*SourcePoolTest"`

Expected: FAIL — `SourcePool`, `SourceKind` и `AcquireResult` ещё не существуют.

- [ ] **Step 3: Реализовать детерминированный пул**

Использовать следующий контракт:

```kotlin
enum class SourceKind { SHORT, LOOP, STREAM, MUSIC }

data class SourceLease(
    val key: Long,
    val sourceId: Int,
    val soundId: String,
    val kind: SourceKind,
    val order: Long,
)

sealed interface AcquireResult {
    data class Acquired(val lease: SourceLease, val evicted: SourceLease?) : AcquireResult
    data object Rejected : AcquireResult
}

class SourcePool(
    private val capacity: Int = 32,
    private val perShortIdLimit: Int = 6,
) {
    fun acquire(soundId: String, kind: SourceKind, sourceId: Int): AcquireResult
    fun release(key: Long)
    fun active(): List<SourceLease>
}
```

Внутри использовать `LinkedHashMap<Long, SourceLease>` и монотонный `nextKey/order`. Сначала соблюсти per-ID limit для `SHORT`, затем общий capacity. Вытеснять строго самый старый `SHORT`; при отсутствии вытесняемых источников вернуть `Rejected`, не изменяя текущие записи. Возвращённый `evicted` backend обязан остановить и удалить до запуска нового источника.

- [ ] **Step 4: Написать падающие тесты громкости**

```kotlin
@Test fun `category and stream gain are multiplied and clamped`() {
    val volumes = AudioVolumes(master = 0.5f, ui = 0.4f)
    assertEquals(0.1f, AudioGain.effectiveGain("audio/ui/click.wav", volumes, 0.5f), absoluteTolerance = 1e-6f)
    assertEquals(1f, AudioGain.effectiveGain("other", volumes.copy(master = 2f), 2f))
    assertEquals(0f, AudioGain.effectiveGain("other", volumes, -1f))
}
```

Отдельными тестами закрепить префиксы `audio/ui/`, `audio/combat/`, `audio/music/`, `audio/planets/`, коэффициент `1` для остальных ID и независимость двух разных `streamVolume`.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*AudioGainTest"`

Expected: FAIL — `AudioGain` отсутствует.

- [ ] **Step 5: Реализовать громкость, прогнать тесты и закоммитить**

`AudioGain.categoryVolume(id, volumes)` выбирает один из пяти коэффициентов. `effectiveGain` возвращает `(volumes.master * categoryVolume * streamVolume).coerceIn(0f, 1f)`; для эффектов и циклов `streamVolume = 1f`.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*SourcePoolTest" --tests "*AudioGainTest"`

Expected: PASS.

```bash
git add audio-openal/src/main/kotlin/org/oncraft/audio/openal/SourcePool.kt audio-openal/src/main/kotlin/org/oncraft/audio/openal/AudioGain.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/SourcePoolTest.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/AudioGainTest.kt
git commit -m "feat: bound OpenAL sources and gains"
```

---

### Task 4: Детерминированный плейлист и round-robin scheduler

**Files:**
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/PlaylistController.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/StreamScheduler.kt`
- Test: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/PlaylistControllerTest.kt`
- Test: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/StreamSchedulerTest.kt`

**Interfaces:**
- Consumes: `PlaylistMode`; не зависит от OpenAL, файлов и аудиоустройства.
- Produces: текущий/следующий/предыдущий трек и справедливую последовательность stream handles с generation tokens.

- [ ] **Step 1: Написать падающие тесты плейлиста**

Проверить:

- `SEQUENTIAL`: `a → b → c → null` без repeat;
- `repeat = true`: после `c` снова `a`, `previous` с первого переходит на последний;
- без repeat `previous` на первом остаётся на первом, `next` после последнего возвращает `null`;
- `next` и `previous` после ручного переключения продолжают от новой позиции;
- два `SHUFFLE` с одинаковым seed дают одинаковый порядок, другой seed не меняет исходный список;
- перемешанный порядок создаётся один раз, а не заново при каждом `next`;
- `size` позволяет backend ограничить число попыток запуска битых треков.

```kotlin
val first = PlaylistController(listOf("a", "b", "c"), PlaylistMode.SEQUENTIAL, repeat = true, seed = 7)
assertEquals("a", first.current())
assertEquals("b", first.next())
assertEquals("a", first.previous())
assertEquals("c", first.previous())
```

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*PlaylistControllerTest"`

Expected: FAIL — контроллер отсутствует.

- [ ] **Step 2: Реализовать плейлист**

`PlaylistController` требует непустой список, копирует его и хранит порядок индексов. Для `SHUFFLE` использовать `indices.shuffled(kotlin.random.Random(seed))`. Методы:

```kotlin
class PlaylistController(ids: List<String>, mode: PlaylistMode, val repeat: Boolean, seed: Long) {
    val size: Int
    fun current(): String
    fun next(): String?
    fun previous(): String
}
```

`next` на последнем элементе возвращает первый только при repeat, иначе `null`. `previous` всегда возвращает допустимый трек: на первом остаётся на месте без repeat и переходит на последний с repeat. Порядок shuffle остаётся фиксированным для всего controller.

- [ ] **Step 3: Написать падающие тесты scheduler**

```kotlin
@Test fun `two streams are pumped round robin`() {
    val scheduler = StreamScheduler<String>()
    scheduler.add(handleId = 1, generation = 10, value = "a")
    scheduler.add(handleId = 2, generation = 20, value = "b")

    assertEquals(listOf("a", "b", "a", "b"), List(4) { scheduler.nextActive()?.value })
}
```

Добавить тесты: pause исключает только указанный handle, resume возвращает его в rotation; remove одного потока не меняет value другого; `remove` со старым generation ничего не удаляет; stale `isCurrent` возвращает false; пустой и полностью paused scheduler возвращают `null`.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*StreamSchedulerTest"`

Expected: FAIL — scheduler отсутствует.

- [ ] **Step 4: Реализовать scheduler и закоммитить**

Использовать `LinkedHashMap<Long, Entry<T>>`, где `Entry` содержит `value`, `generation`, `paused`, а cursor хранит следующий handle. `nextActive` проходит не более текущего числа entries, возвращает `Scheduled(handleId, generation, value)` и сдвигает cursor к следующему активному элементу. `remove(handleId, generation)` удаляет только при совпадении обоих значений и корректно поправляет cursor. Потокобезопасность здесь не нужна: экземпляр принадлежит только audio thread.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*PlaylistControllerTest" --tests "*StreamSchedulerTest"`

Expected: PASS.

```bash
git add audio-openal/src/main/kotlin/org/oncraft/audio/openal/PlaylistController.kt audio-openal/src/main/kotlin/org/oncraft/audio/openal/StreamScheduler.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/PlaylistControllerTest.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/StreamSchedulerTest.kt
git commit -m "feat: schedule audio streams and playlists"
```

---

### Task 5: OpenAL context, короткие эффекты и циклы

**Files:**
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlContext.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/BufferCache.kt`
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBackend.kt`
- Test: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/BufferCacheTest.kt`

**Interfaces:**
- Consumes: backend contract из Task 1, декодеры Task 2, пул и gain Task 3.
- Produces: работающий daemon audio thread, OpenAL device/context, кэшированные короткие звуки, циклы и listener API. Streaming-методы пока безопасно возвращают `INVALID`/false до Task 6.

- [ ] **Step 1: Написать падающий тест безопасной очистки кэша**

```kotlin
@Test fun `clear removes only unreferenced buffers`() {
    val cache = BufferCache()
    cache.put("free", 10)
    cache.put("active", 20)
    cache.retain("active")

    assertEquals(listOf(10), cache.clearUnused())
    assertEquals(20, cache.bufferId("active"))
    assertNull(cache.bufferId("free"))

    cache.release("active")
    assertEquals(listOf(20), cache.clearUnused())
}
```

Добавить тесты: повторный `retain`/`release` учитывает несколько источников; release ниже нуля не опускает счётчик; повторная загрузка того же ID не заменяет buffer.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*BufferCacheTest"`

Expected: FAIL — `BufferCache` отсутствует.

- [ ] **Step 2: Реализовать кэш ссылок**

`BufferCache` хранит `soundId → bufferId` и reference count. `retain` вызывается при привязке buffer к источнику, `release` — при остановке/удалении источника. `clearUnused` возвращает IDs для `alDeleteBuffers` и удаляет только записи с нулевым refcount. Кэш доступен только audio thread.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*BufferCacheTest"`

Expected: PASS.

- [ ] **Step 3: Реализовать lifecycle OpenAL device/context**

`OpenAlContext` открывается и закрывается только на audio thread:

```kotlin
val device = ALC10.alcOpenDevice(null as CharSequence?)
val context = ALC10.alcCreateContext(device, null as IntBuffer?)
check(ALC10.alcMakeContextCurrent(context))
val alcCapabilities = ALC.createCapabilities(device)
AL.createCapabilities(alcCapabilities)
```

Проверять нулевые device/context и выбрасывать `IllegalStateException` с понятной операцией. `close` идемпотентно выполняет `alcMakeContextCurrent(0)`, `alcDestroyContext`, `alcCloseDevice`; ошибка закрытия не маскирует исходную ошибку инициализации.

- [ ] **Step 4: Создать daemon command loop и fail-safe конструктор**

`OpenAlBackend.create()` запускает daemon thread `oncraft-openal`, инициализирует там `OpenAlContext` и ограниченно ждёт результат инициализации не более 5 секунд. При ошибке закрывает частично созданные ресурсы и выбрасывает исключение вызывающему, не оставляя поток.

Все public Unit-методы помещают неизменяемые команды в `LinkedBlockingQueue`. Audio thread обрабатывает ограниченную партию команд, затем удаляет завершённые короткие источники; blocking wait не превышает 10 мс. `close` отправляет завершающую команду, ждёт завершения не более 5 секунд и идемпотентен. Повторный вызов после close безопасно игнорируется. `isMusicPlaying` и `isStreamPlaying` читают атомарно публикуемое состояние, не выполняя AL-запросов с caller thread.

- [ ] **Step 5: Реализовать кэшированные buffers, `play` и `playAt`**

ID разрешается в файл как прежде: корень берётся из `System.getProperty("oncraft.assets.dir")` с default `content/assets`, затем `File(rootPath, id)`. При первом ID полностью декодировать файл через `DecoderFactory` порциями по 16 КиБ в `ByteArrayOutputStream`, создать `AL_FORMAT_MONO16` или `AL_FORMAT_STEREO16` buffer и сохранить в `BufferCache`. Использовать direct little-endian `ByteBuffer`; освобождать native memory после `alBufferData`.

Для каждого запуска:

1. `alGenSources` на audio thread;
2. `SourcePool.acquire(id, SHORT, sourceId)`;
3. при `Rejected` удалить новый source и выдать rate-limited диагностику;
4. при `evicted` остановить/удалить старый source и сделать `BufferCache.release`;
5. привязать buffer, установить gain и retain;
6. для `play` задать `AL_SOURCE_RELATIVE = AL_TRUE` и `AL_ROLLOFF_FACTOR = 0`;
7. для `playAt` задать `AL_POSITION`, `AL_SOURCE_RELATIVE = AL_FALSE`, `AL_ROLLOFF_FACTOR = 1`;
8. `alSourcePlay`.

Реaper удаляет источники с state не `AL_PLAYING`, освобождает pool key и buffer reference. Ошибка конкретного файла логируется с ID и не прерывает command loop.

- [ ] **Step 6: Реализовать циклы и listener**

`playLoop(id)` повторно использует существующий loop для ID, не создавая дубликат. Новый loop получает `SourceKind.LOOP`, кэшированный buffer, `AL_LOOPING = AL_TRUE`, нулевой rolloff и актуальный gain. `stopLoop(id)` останавливает только этот ID; `stopAllLoops` не трогает короткие эффекты и будущую музыку/потоки.

`setListener` устанавливает `AL_POSITION` и `AL_ORIENTATION` из шести float: forward xyz, затем up xyz. `applyVolumes` сохраняет immutable `AudioVolumes` и пересчитывает gain всех активных leases. `clearCache` вызывает `BufferCache.clearUnused`, не удаляя активные buffers.

- [ ] **Step 7: Проверить компиляцию и JVM-тесты, закоммитить**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*BufferCacheTest" :audio-openal:compileKotlin`

Expected: PASS; native device для этих проверок не требуется.

```bash
git add audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlContext.kt audio-openal/src/main/kotlin/org/oncraft/audio/openal/BufferCache.kt audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBackend.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/BufferCacheTest.kt
git commit -m "feat: play OpenAL effects and loops"
```

---

### Task 6: Независимые потоки и основной музыкальный плейлист

**Files:**
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlStream.kt`
- Modify: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBackend.kt`
- Test: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/StreamSchedulerTest.kt`

**Interfaces:**
- Consumes: PCM decoders, `SourcePool`, `StreamScheduler`, `PlaylistController`, `AudioStreamHandle` и gains.
- Produces: четырехбуферные независимые потоки и основной музыкальный канал с playlist controls.

- [ ] **Step 1: Дописать падающие scheduler-тесты жизненного цикла**

Добавить проверки, которые воспроизводят интеграционные инварианты без аудиоустройства:

- после `pause(1)` последовательность `b, b`, после `resume(1)` снова появляется `a`;
- `remove(1, staleGeneration)` не останавливает запись с новым generation;
- после настоящего `remove(1, currentGeneration)` handle 1 больше не возвращается, handle 2 продолжает обслуживаться;
- остановка и повторное добавление под тем же handle с новым generation не позволяет старой команде удалить новый entry.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test --tests "*StreamSchedulerTest"`

Expected: FAIL до добавления отсутствующих guard-методов; если базовые guards уже реализованы в Task 4, зафиксировать PASS как регрессионную защиту и не менять API ради искусственного FAIL.

- [ ] **Step 2: Реализовать один `OpenAlStream`**

Объект создаётся и используется только audio thread и содержит:

- handle ID, generation, decoder, pool key и один OpenAL source;
- ровно четыре собственных AL buffers;
- position?, streamVolume, paused/finished/eof flags;
- методы `pumpOne`, `pause`, `resume`, `stop`, `setVolume`.

При старте открыть decoder, выделить source и buffers, заполнить до четырёх chunks по 16 КиБ и вызвать `alSourcePlay`. `pumpOne` обрабатывает не более одного `AL_BUFFERS_PROCESSED` буфера: unqueue → decoder.read → при данных bufferData/queue, при EOF пометить eof. За один scheduler round каждый активный stream получает не более одного `pumpOne`.

Если source остановился из-за underrun, но queued buffers остаются, снова вызвать `alSourcePlay`. Pause не подаёт PCM и сохраняет decoder position; resume продолжает тот же source. После EOF и обработки всех queued buffers поток завершается. `stop` идемпотентно делает source stop, unqueue всех buffers, delete buffers/source, decoder.close и `SourcePool.release`.

- [ ] **Step 3: Интегрировать независимые `startStream` controls**

Backend ведёт `nextHandleId` от 1 и создаёт публичный handle через `AudioStreamHandle.of(id)` из `:audio-engine`. `startStream` отправляет команду с `CompletableFuture<AudioStreamHandle>` и ограниченно ждёт результат не более 2 секунд: фактическое выделение source и buffers остаётся на audio thread, а caller получает INVALID при ошибке, отказе пула или timeout. При timeout future отменяется; если audio thread всё же завершил запуск позже, он немедленно останавливает этот невостребованный stream, чтобы не оставлять звук без валидного handle. Для каждого запуска увеличивать generation и регистрировать stream в scheduler. Позиционный stream использует те же source parameters, что `playAt`; без позиции — relative и rolloff 0. При отказе пула вернуть `AudioStreamHandle.INVALID`, не меняя существующие потоки.

`pauseStream`, `resumeStream`, `stopStream`, `setStreamVolume` находят запись по handle и текущему generation; INVALID и уже закрытые handles игнорируются. `isStreamPlaying` возвращает true только для существующего, не paused и не finished потока. Состояния публикуются в lock-free immutable snapshot или concurrent map; caller threads не обращаются к `OpenAlStream`.

Каждый loop command loop после ограниченной партии команд вызывает один round scheduler. Ошибка decoder/OpenAL одного потока логируется, останавливает только его и не отменяет остальные entries.

- [ ] **Step 4: Реализовать основной музыкальный канал**

Хранить отдельные `musicStream`, `musicGeneration`, `playlist` и `currentMusicId`. Музыка использует `SourceKind.MUSIC` и тот же четырехбуферный `OpenAlStream`, но не смешивает её handle с пользовательскими streams.

- `playMusic(id)`: если тот же ID уже активен — ничего не делать; иначе заменить основной канал playlist из одного ID, `SEQUENTIAL`, `repeat = false`;
- `playPlaylist`: пустой список игнорировать; непустой заменить только музыку и запустить `current()`;
- EOF музыки: запросить `next()`, при null остановить только основной канал;
- `nextTrack`: немедленно переключиться на `next()`; при конце без repeat остановить музыку;
- `previousTrack`: переключиться на `previous()`;
- `stopMusic` и `stopPlaylist`: остановить только основной канал и очистить его playlist/state;
- `isMusicPlaying`: отражает активный не paused основной канал.

При ошибке трека пробовать следующий не более `playlist.size` попыток на одну последовательность запуска, чтобы repeat с полностью битым списком не создавал бесконечный цикл. Если все попытки неудачны, остановить только музыку; независимые streams продолжают работать.

- [ ] **Step 5: Завершить live gain, cache и close**

`applyVolumes` обновляет gain коротких эффектов, loops, музыки и каждого независимого stream с учётом его индивидуального multiplier. `setStreamVolume` ограничивает итог через `AudioGain`, не затрагивая другие handles. `clearCache` по-прежнему затрагивает только `BufferCache`; streaming buffers никогда в него не добавляются.

`close` останавливает все streams и музыку до удаления кэшированных buffers, затем удаляет оставшиеся sources/buffers, закрывает decoders и `OpenAlContext`. Повторный close и любые handles после close безопасны. Новый запуск получает новый generation, поэтому поздняя команда старого запуска не может очистить новый.

- [ ] **Step 6: Прогнать точечные проверки и закоммитить**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test :audio-openal:compileKotlin`

Expected: PASS всех JVM-тестов; native smoke остаётся отдельной задачей.

```bash
git add audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlStream.kt audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBackend.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/StreamSchedulerTest.kt
git commit -m "feat: stream independent audio and playlists"
```

---

### Task 7: Подключение Compose и LWJGL entry points

**Files:**
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBootstrap.kt`
- Modify: `ui-desktop/build.gradle.kts`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt`
- Modify: `render-lwjgl/build.gradle.kts`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`

**Interfaces:**
- Consumes: `OpenAlBackend.create()` и `AudioEngine.install/close`.
- Produces: автоматическую установку одного backend в desktop entry points; домен и CLI остаются без аудиоустройства.

- [ ] **Step 1: Реализовать fail-safe bootstrap**

`OpenAlBootstrap.install()` вызывает `AudioEngine.install(OpenAlBackend.create())`. При `Exception` или `LinkageError` выводит одну диагностику и оставляет текущий `NoopAudioBackend`; частично созданный backend обязан быть закрыт внутри `create`. Метод не возвращает новый публичный аудио-API и не вызывается из доменных модулей.

- [ ] **Step 2: Подключить `:audio-openal` к двум приложениям**

Добавить `implementation(project(":audio-openal"))` только в `ui-desktop` и `render-lwjgl`. Не добавлять зависимость в `:app`, slices, domain или `:audio-engine`.

- [ ] **Step 3: Инициализировать и закрывать звук в Compose**

В `ui-desktop/.../Main.kt` изменить только entry point и close callback: вызвать `OpenAlBootstrap.install()` до `application`, а в `onCloseRequest` сначала `AudioEngine.close()`, затем существующий `exitApplication()`. Все текущие вызовы `AudioEngine` и пять слайдеров оставить без изменения смысла.

- [ ] **Step 4: Инициализировать и закрывать звук в LWJGL**

В `LwjglMain.kt` вызвать `OpenAlBootstrap.install()` в начале `main`. В существующем `finally` добавить `AudioEngine.close()` рядом с текущими `renderer.close()` и `client.close()`, сохранив порядок освобождения остальных ресурсов. Сетевой поток по-прежнему не выполняет ни OpenGL, ни OpenAL calls: он может только вызывать публичный facade, который ставит команды в audio queue.

- [ ] **Step 5: Скомпилировать только затронутые entry points и закоммитить**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :ui-desktop:compileKotlin`

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :render-lwjgl:compileKotlin`

Expected: PASS обеих команд последовательно; запуск приложений и полный build не выполнять.

```bash
git add audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBootstrap.kt ui-desktop/build.gradle.kts ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt render-lwjgl/build.gradle.kts render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt
git commit -m "feat: install OpenAL in desktop entry points"
```

---

### Task 8: Opt-in native smoke и финальная приёмка

**Files:**
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlSmoke.kt`
- Modify: `audio-openal/build.gradle.kts`

**Interfaces:**
- Consumes: реальный backend и существующие `content/assets/audio/ui/click.wav`, `content/assets/audio/ui/Bubble_Paff.mp3`.
- Produces: ручной `openAlSmoke`, который проверяет native lifecycle без субъективной оценки слышимости и не входит в headless tests.

- [ ] **Step 1: Добавить отдельный smoke entry point**

`OpenAlSmoke.kt` содержит `main` и выполняет:

1. проверить наличие двух fixture files относительно project root;
2. установить backend через `OpenAlBootstrap.install()`;
3. `play(click.wav)`;
4. одновременно `startStream(click.wav)` и `startStream(MP3)`, проверить оба handle не INVALID;
5. коротко подождать, pause/resume первый stream и проверить state, оставив его активным;
6. запустить playlist из несуществующего ID и MP3, дождаться пропуска битого трека и проверить, что независимый stream продолжает играть; вызвать `nextTrack()` и `previousTrack()`;
7. вызвать `setListener` и `playAt`, затем остановить второй независимый stream;
8. остановить оставшийся stream/playlist, дважды `AudioEngine.close()` и вывести `OPENAL_SMOKE_OK`.

Использовать `try/finally`, чтобы close выполнялся и при failed check. Никакого бесконечного цикла и интерактивного ожидания; общая длительность ограничена несколькими секундами.

- [ ] **Step 2: Добавить JavaExec task, не связанный с обычным test**

В `audio-openal/build.gradle.kts`:

```kotlin
tasks.register<JavaExec>("openAlSmoke") {
    group = "verification"
    description = "Runs opt-in OpenAL native smoke checks"
    dependsOn("classes")
    classpath = sourceSets.main.get().runtimeClasspath
    workingDir = rootDir
    mainClass.set("org.oncraft.audio.openal.OpenAlSmokeKt")
}
```

Не добавлять `openAlSmoke` в `check`, `test` или общий build. Не запускать его автоматически на headless CI.

- [ ] **Step 3: Прогнать финальные JVM-проверки последовательно**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-engine:test`

Expected: PASS.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:test`

Expected: PASS всех decoder/pool/gain/playlist/scheduler/cache tests.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :ui-desktop:compileKotlin :render-lwjgl:compileKotlin`

Expected: PASS без запуска полного многомодульного build.

- [ ] **Step 4: Проверить удаление JavaSound и отсутствие лишних файлов**

Run: `git grep -n -E "javax\.sound\.sampled|mp3spi" -- audio-engine audio-openal ui-desktop render-lwjgl`

Expected: совпадений нет; exit code 1 от `git grep` здесь означает успешную проверку отсутствия.

Run: `git diff --check`

Expected: whitespace errors отсутствуют.

Run: `git status --short`

Expected: среди изменений только аудио/entry-point файлы этой работы и заранее существующие чужие изменения; `render-bridge` и `.agents/skills/token-efficient-gamedev` не добавлять в коммиты.

- [ ] **Step 5: Запустить native smoke только после явного подтверждения пользователя**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false :audio-openal:openAlSmoke`

Expected: процесс завершается сам и выводит `OPENAL_SMOKE_OK`. Если аудиоустройство недоступно, зафиксировать диагностику как ограничение окружения, не возвращать JavaSound fallback и не заявлять native PASS.

- [ ] **Step 6: Закоммитить smoke и итоговые проверки**

```bash
git add audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlSmoke.kt audio-openal/build.gradle.kts
git commit -m "test: add opt-in OpenAL native smoke"
```

В итоговом отчёте перечислить фактически запущенные команды и их результаты отдельно: JVM tests, compile и native smoke. Не утверждать слышимость или кроссплатформенность, которые этот набор не проверяет.
