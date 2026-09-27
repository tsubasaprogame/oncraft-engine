package org.oncraft.audio

import java.io.File
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl
import javax.sound.sampled.spi.AudioFileReader

/**
 * TD-audio: звуковой движок.
 * WAV-эффекты через Clip (кэш, fire-and-forget).
 * MP3 — следующим коммитом.
 * Fail-safe: файла нет — silent.
 */
object AudioEngine {

    private val rootPath: String by lazy {
        System.getProperty("oncraft.assets.dir") ?: "content/assets"
    }

    // c.4.2: пул клипов на каждый звук. Позволяет играть звук несколько раз
    // накладываясь, без обрезания предыдущего.
    private val POOL_SIZE = 6
    private val pool = mutableMapOf<String, MutableList<Clip?>>()
    private val loadFailed = mutableSetOf<String>()

    // c.8.1: раздельные громкости. Эффективная = master * category.
    var masterVolume: Float = 0.7f
    var musicSpaceVolume: Float = 0.6f
    var musicPlanetVolume: Float = 0.6f
    var uiVolume: Float = 0.8f
    var combatVolume: Float = 0.8f

    private fun categoryVolume(id: String): Float = when {
        id.startsWith("audio/ui/") -> uiVolume
        id.startsWith("audio/combat/") -> combatVolume
        id.startsWith("audio/music/") -> musicSpaceVolume
        id.startsWith("audio/planets/") -> musicPlanetVolume
        else -> 1f
    }

    fun play(id: String) {
        try {
            val clips = getOrLoadPool(id) ?: return
            // Ищем свободный clip.
            val free = clips.firstOrNull { it != null && !it.isRunning }
            val clip = if (free != null) {
                free
            } else {
                clips.firstOrNull { it != null }
            }
            if (clip == null) return
            clip.stop()
            clip.framePosition = 0
            applyVolume(clip, masterVolume * categoryVolume(id))
            clip.start()
        } catch (e: Exception) {
            System.err.println("[Audio] play '$id' failed: ${e.message}")
        }
    }

    /**
     * c.4.2: загружает пул клипов для одного id.
     * Первый load — читает файл и создаёт POOL_SIZE копий через клонирование данных.
     */
    private fun getOrLoadPool(id: String): List<Clip?>? {
        if (loadFailed.contains(id)) return null
        pool[id]?.let { return it }

        val result = try {
            val file = File(rootPath, id)
            if (!file.exists()) {
                System.err.println("[Audio] not found: ${file.absolutePath}")
                loadFailed += id
                return null
            }
            val clips = mutableListOf<Clip?>()
            repeat(POOL_SIZE) {
                clips += try {
                    // c.8.7: используем loadStream с обходом mp3spi для WAV.
                    val stream = loadStream(file)
                    val sourceFormat = stream.format
                    val targetFormat = javax.sound.sampled.AudioFormat(
                        javax.sound.sampled.AudioFormat.Encoding.PCM_SIGNED,
                        44100f, 16, 2, 4, 44100f, false
                    )
                    val converted = if (AudioSystem.isConversionSupported(targetFormat, sourceFormat)) {
                        AudioSystem.getAudioInputStream(targetFormat, stream)
                    } else {
                        stream
                    }
                    val clip = AudioSystem.getClip()
                    clip.open(converted)
                    clip
                } catch (e: Exception) {
                    System.err.println("[Audio] clip instance '$id' failed: ${e.message}")
                    null
                }
            }
            clips
        } catch (e: Exception) {
            System.err.println("[Audio] load pool '$id' failed: ${e.message}")
            loadFailed += id
            return null
        }
        pool[id] = result
        return result
    }

    private fun applyVolume(clip: Clip, volume: Float) {
        try {
            val control = clip.getControl(javax.sound.sampled.FloatControl.Type.MASTER_GAIN)
                as javax.sound.sampled.FloatControl
            val db = if (volume <= 0f) -80f else (20.0 * kotlin.math.log10(volume.toDouble())).toFloat()
            control.value = db.coerceIn(-80f, 6f)
        } catch (e: Exception) {
            // no volume control — ignore
        }
    }

    /**
     * c.8.7: mp3spi SPI перехватывает WAV и падает с "Index 15".
     * Решение — вручную перебираем AudioFileReader'ы, пропуская mp3-провайдеры для WAV.
     */
    private fun loadStream(file: File): AudioInputStream {
        val ext = file.extension.lowercase()
        if (ext == "wav") {
            // JDK 17: AudioSystem.getAudioFileReaders() private. ServiceLoader даёт тот же список.
            val readers = java.util.ServiceLoader.load(AudioFileReader::class.java)
            for (provider in readers) {
                val name = provider.javaClass.name
                if (name.contains("Mpeg", ignoreCase = true) ||
                    name.contains("Mp3", ignoreCase = true) ||
                    name.contains("Tritonus", ignoreCase = true)) {
                    continue
                }
                try {
                    return provider.getAudioInputStream(file)
                } catch (_: Exception) {
                    // следующая попытка
                }
            }
        }
        // Fallback — стандартный путь (для MP3 работает через mp3spi).
        return AudioSystem.getAudioInputStream(file)
    }

    // ---- Music streaming (SourceDataLine, MP3 + WAV) ----

    /**
     * c.3.6: плавное появление музыки. Читает MASTER_GAIN с SourceDataLine.
     * Если контрол недоступен — просто ничего не делает.
     */
    private fun fadeInLine(line: javax.sound.sampled.SourceDataLine, targetVolume: Float, durationMs: Long) {
        try {
            val ctrl = line.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl ?: return
            val steps = 20
            val sleepMs = durationMs / steps
            val minDb = -60f
            val maxDb = if (targetVolume <= 0f) -80f
                        else (20.0 * kotlin.math.log10(targetVolume.toDouble())).toFloat().coerceIn(-60f, 6f)
            ctrl.value = minDb
            for (i in 1..steps) {
                val frac = i.toFloat() / steps
                ctrl.value = minDb + (maxDb - minDb) * frac
                Thread.sleep(sleepMs)
            }
            ctrl.value = maxDb
        } catch (e: Exception) {
            System.err.println("[Audio] fade-in failed: ${e.message}")
        }
    }

    private var musicThread: Thread? = null
    private var musicLine: javax.sound.sampled.SourceDataLine? = null
    @Volatile private var musicStopFlag = java.util.concurrent.atomic.AtomicBoolean(true)
    private var currentMusicId: String? = null

    /**
     * Стриминг музыки. Не грузит файл в память — читает байты порциями.
     * Поддержка MP3 через mp3spi SPI (javax.sound.sampled).
     */
    fun playMusic(id: String) {
        if (currentMusicId == id && musicThread?.isAlive == true) return
        stopMusic()
        currentMusicId = id

        // Каждый поток получает СВОЙ флаг. Старый больше никто не сбросит.
        val myFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        musicStopFlag = myFlag

        val t = Thread {
            var myLine: javax.sound.sampled.SourceDataLine? = null
            try {
                val file = File(rootPath, id)
                if (!file.exists()) {
                    System.err.println("[Audio] music not found: ${file.absolutePath}")
                    return@Thread
                }
                val sourceStream = loadStream(file)
                val sourceFormat = sourceStream.format
                val targetFormat = javax.sound.sampled.AudioFormat(
                    javax.sound.sampled.AudioFormat.Encoding.PCM_SIGNED,
                    44100f, 16, 2, 4, 44100f, false
                )
                val stream = if (AudioSystem.isConversionSupported(targetFormat, sourceFormat)) {
                    AudioSystem.getAudioInputStream(targetFormat, sourceStream)
                } else {
                    sourceStream
                }
                val info = javax.sound.sampled.DataLine.Info(
                    javax.sound.sampled.SourceDataLine::class.java,
                    stream.format,
                    stream.frameLength.toInt().coerceAtLeast(4096)
                )
                val line = AudioSystem.getLine(info) as javax.sound.sampled.SourceDataLine
                line.open(stream.format, 16384)
                myLine = line
                musicLine = line
                line.start()
                fadeInLine(line, masterVolume * categoryVolume(id), 500)

                val buffer = ByteArray(4096)
                while (!myFlag.get()) {
                    val n = stream.read(buffer, 0, buffer.size)
                    if (n == -1) break
                    line.write(buffer, 0, n)
                }
                line.drain()
                line.stop()
                line.close()
                stream.close()
                sourceStream.close()
            } catch (e: Exception) {
                System.err.println("[Audio] music '$id' failed: ${e.message}")
            } finally {
                // Не затирать musicLine нового потока.
                if (musicLine === myLine) musicLine = null
            }
        }
        t.isDaemon = true
        musicThread = t
        t.start()
    }

    fun stopMusic() {
        val line = musicLine
        val t = musicThread
        musicLine = null
        musicThread = null
        currentMusicId = null
        musicStopFlag.set(true)
        try { line?.stop() } catch (_: Exception) {}
        try { line?.flush() } catch (_: Exception) {}
        t?.interrupt()
    }

    fun isMusicPlaying(): Boolean = currentMusicId != null

    /**
     * c.8.3: применить текущие громкости ко ВСЕМУ играющему звуку.
     * Вызывается при смене слайдеров в настройках.
     */
    fun applyVolumesLive() {
        // Music line — категория по currentMusicId
        try {
            val line = musicLine
            if (line != null && line.isOpen) {
                val ctrl = line.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl
                if (ctrl != null) {
                    val id = currentMusicId ?: ""
                    val v = (masterVolume * categoryVolume(id)).coerceIn(0f, 1f)
                    val db = if (v <= 0.001f) -80f
                             else (20.0 * kotlin.math.log10(v.toDouble())).toFloat().coerceIn(-80f, 6f)
                    ctrl.value = db
                }
            }
        } catch (e: Exception) {
            System.err.println("[Audio] applyVolumesLive music failed: ${e.message}")
        }

        // Sfx clips — категория по id записи в pool
        try {
            pool.forEach { (id, clips) ->
                clips.forEach { clip ->
                    if (clip != null && clip.isRunning) {
                        applyVolume(clip, masterVolume * categoryVolume(id))
                    }
                }
            }
            activeLoops.forEach { (id, clip) ->
                if (clip.isRunning) applyVolume(clip, masterVolume * categoryVolume(id))
            }
        } catch (e: Exception) {
            System.err.println("[Audio] applyVolumesLive sfx failed: ${e.message}")
        }
    }

    fun clearCache() {
        pool.values.forEach { clips -> clips.forEach { it?.close() } }
        pool.clear()
        loadFailed.clear()
    }

    private val activeLoops = mutableMapOf<String, Clip>()

    /** c.3.4: зацикленный звук (ambient). Возвращает id для stopLoop. */
    fun playLoop(id: String) {
        try {
            val clips = getOrLoadPool(id) ?: return
            val clip = clips.firstOrNull { it != null } ?: return
            clip.stop()
            clip.framePosition = 0
            clip.loop(Clip.LOOP_CONTINUOUSLY)
            applyVolume(clip, masterVolume * categoryVolume(id))
            activeLoops[id] = clip
        } catch (e: Exception) {
            System.err.println("[Audio] playLoop '$id' failed: ${e.message}")
        }
    }

    fun stopLoop(id: String) {
        activeLoops.remove(id)?.let { clip ->
            try { clip.stop() } catch (_: Exception) {}
        }
    }

    fun stopAllLoops() {
        activeLoops.keys.toList().forEach { stopLoop(it) }
    }
}
