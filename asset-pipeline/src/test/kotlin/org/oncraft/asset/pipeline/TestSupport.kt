package org.oncraft.asset.pipeline

import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories

internal fun writePng(
    path: Path,
    color: Int = 0xFF3366CC.toInt(),
    width: Int = 4,
    height: Int = 3,
) {
    path.parent?.createDirectories()
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.color = Color(color, true)
        graphics.fillRect(0, 0, width, height)
    } finally {
        graphics.dispose()
    }
    check(ImageIO.write(image, "png", path.toFile())) { "PNG writer is unavailable" }
}

internal fun awaitChanges(
    watcher: AssetWatcher,
    timeoutMillis: Long = 10_000,
): List<Path> {
    val deadline = System.nanoTime() + timeoutMillis * 1_000_000
    while (System.nanoTime() < deadline) {
        val changes = watcher.poll()
        if (changes.isNotEmpty()) return changes
        Thread.sleep(25)
    }
    return watcher.poll()
}

internal fun awaitValue(
    timeoutMillis: Long = 10_000,
    block: () -> ImportOutcome?,
): ImportOutcome? {
    var result: ImportOutcome? = null
    awaitCondition(timeoutMillis) {
        result = block()
        result != null
    }
    return result
}

internal fun awaitCondition(
    timeoutMillis: Long = 10_000,
    block: () -> Boolean,
): Boolean {
    val deadline = System.nanoTime() + timeoutMillis * 1_000_000
    while (System.nanoTime() < deadline) {
        if (block()) return true
        Thread.sleep(25)
    }
    return block()
}
