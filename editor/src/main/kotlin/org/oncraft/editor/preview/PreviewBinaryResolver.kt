package org.oncraft.editor.preview

import java.nio.file.Files
import java.nio.file.Path

/**
 * Resolves the `oncraft-scene-preview` executable.
 *
 * Order (frozen contract):
 * 1. explicit constructor argument;
 * 2. `oncraft.scene.preview` system property;
 * 3. `ONCRAFT_SCENE_PREVIEW` environment variable;
 * 4. `render-client-rs/target/release/oncraft-scene-preview.exe`;
 * 5. `render-client-rs/target/debug/oncraft-scene-preview.exe`.
 *
 * Property/environment/relative candidates are only accepted when they point at
 * an existing regular file; an explicit argument is returned even when missing
 * so the renderer can report the exact path the owner configured.
 */
object PreviewBinaryResolver {

    const val PROPERTY: String = "oncraft.scene.preview"
    const val ENVIRONMENT: String = "ONCRAFT_SCENE_PREVIEW"
    const val RELEASE_CANDIDATE: String =
        "render-client-rs/target/release/oncraft-scene-preview.exe"
    const val DEBUG_CANDIDATE: String =
        "render-client-rs/target/debug/oncraft-scene-preview.exe"

    fun resolve(
        explicit: Path? = null,
        property: String? = System.getProperty(PROPERTY),
        environment: String? = System.getenv(ENVIRONMENT),
        workingDirectory: Path = Path.of(System.getProperty("user.dir", ".")),
    ): Path? {
        explicit?.let { return it }

        configured(property)?.let { return it }
        configured(environment)?.let { return it }

        for (candidate in listOf(RELEASE_CANDIDATE, DEBUG_CANDIDATE)) {
            val path = runCatching { workingDirectory.resolve(candidate) }.getOrNull() ?: continue
            if (runCatching { Files.isRegularFile(path) }.getOrDefault(false)) return path
        }
        return null
    }

    /** Human-readable list of the locations that were searched. */
    fun describe(
        explicit: Path?,
        property: String? = System.getProperty(PROPERTY),
        environment: String? = System.getenv(ENVIRONMENT),
        workingDirectory: Path = Path.of(System.getProperty("user.dir", ".")),
    ): String = buildList {
        explicit?.let { add("explicit: $it") }
        configured(property)?.let { add("property $PROPERTY: $it") }
        configured(environment)?.let { add("environment $ENVIRONMENT: $it") }
        add("release: ${workingDirectory.resolve(RELEASE_CANDIDATE)}")
        add("debug: ${workingDirectory.resolve(DEBUG_CANDIDATE)}")
    }.joinToString("; ")

    private fun configured(raw: String?): Path? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { Path.of(text) }.getOrNull()
            ?.takeIf { runCatching { Files.isRegularFile(it) }.getOrDefault(false) }
    }
}
