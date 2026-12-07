package org.oncraft.asset.pipeline

import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Рекурсивный watcher исходников на `java.nio.file.WatchService`.
 *
 * События собираются фоновым daemon-потоком и дедуплицируются, а [poll]
 * только забирает накопленные пути — он никогда не блокирует игровой цикл.
 *
 * Ограничения платформы: новый подкаталог регистрируется по ENTRY_CREATE, а
 * файлы, уже лежавшие в нём к этому моменту, добавляются сканированием (не все
 * ОС присылают события для них). После [close] watcher событий не отдаёт.
 */
class AssetWatcher(root: Path) : AutoCloseable {

    val root: Path = root.toAbsolutePath().normalize()

    private val service: WatchService = FileSystems.getDefault().newWatchService()
    private val pending: MutableSet<Path> = ConcurrentHashMap.newKeySet()
    private val closed = AtomicBoolean(false)
    private val rescanRequested = AtomicBoolean(false)
    private val thread: Thread

    init {
        require(Files.isDirectory(this.root)) { "Watch root is not a directory: ${this.root}" }
        registerTree(this.root)
        thread = Thread(::runLoop, "asset-watcher[${this.root.fileName}]").apply {
            isDaemon = true
            start()
        }
    }

    /** Забрать накопленные изменения. Не блокирует; пустой список — нет событий. */
    fun poll(): List<Path> {
        if (closed.get()) {
            pending.clear()
            return emptyList()
        }
        if (pending.isEmpty()) return emptyList()
        val snapshot = pending.toList().sortedBy { it.toString() }
        pending.removeAll(snapshot.toSet())
        return snapshot
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        pending.clear()
        try {
            service.close()
        } catch (_: IOException) {
            // Закрытие уже закрытого сервиса не является ошибкой.
        }
        thread.join(CLOSE_JOIN_MILLIS)
    }

    private fun runLoop() {
        while (!closed.get()) {
            val key = try {
                service.take()
            } catch (_: InterruptedException) {
                break
            } catch (_: ClosedWatchServiceException) {
                break
            }
            try {
                process(key)
                // Слить уже готовые события в тот же poll-батч.
                while (true) {
                    val next = service.poll() ?: break
                    process(next)
                }
            } catch (_: ClosedWatchServiceException) {
                break
            } catch (_: RuntimeException) {
                // Одно кривое событие не должно убивать watcher на весь сеанс.
            }

            if (rescanRequested.compareAndSet(true, false)) {
                try {
                    registerTree(root)
                } catch (_: RuntimeException) {
                    // Каталог мог исчезнуть между OVERFLOW и пересканированием.
                }
            }
        }
    }

    private fun process(key: WatchKey) {
        val directory = key.watchable() as? Path
        if (directory == null) {
            key.reset()
            return
        }
        try {
            for (event in key.pollEvents()) {
                if (event.kind() == OVERFLOW) {
                    rescanRequested.set(true)
                    continue
                }
                val name = event.context() as? Path ?: continue
                val child = directory.resolve(name).toAbsolutePath().normalize()
                if (!child.startsWith(root)) continue

                if (Files.isDirectory(child)) {
                    if (event.kind() == ENTRY_CREATE) {
                        registerTree(child)
                        markExistingFiles(child)
                    }
                    continue
                }

                if (event.kind() == ENTRY_DELETE || Files.isRegularFile(child)) {
                    pending.add(child)
                }
            }
        } finally {
            key.reset()
        }
    }

    private fun registerTree(start: Path) {
        if (!Files.isDirectory(start)) return
        Files.walk(start).use { stream ->
            stream.filter { Files.isDirectory(it) }.forEach { directory ->
                try {
                    directory.register(service, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE)
                } catch (_: ClosedWatchServiceException) {
                    // watcher закрывают параллельно — штатное завершение.
                }
            }
        }
    }

    private fun markExistingFiles(directory: Path) {
        if (!Files.isDirectory(directory)) return
        Files.walk(directory).use { stream ->
            stream
                .filter { Files.isRegularFile(it) }
                .map { it.toAbsolutePath().normalize() }
                .forEach { pending.add(it) }
        }
    }

    private companion object {
        const val CLOSE_JOIN_MILLIS: Long = 2_000
    }
}
