package org.oncraft.input

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Outcome of loading a user input profile. */
enum class InputSettingsLoadStatus {
    /** A valid profile was loaded. */
    LOADED,

    /** No profile file exists yet; the caller receives the default map. */
    MISSING,

    /** The file exists but is corrupt, outdated or references unknown actions; defaults were used. */
    INVALID,
}

/**
 * Result of [InputSettingsStore.loadResult].
 *
 * [settings] is always usable. On [InputSettingsLoadStatus.INVALID] it is the default map and
 * [message] describes the failure; the original file is left untouched so a user can fix or
 * explicitly reset it.
 */
data class InputSettingsLoadResult(
    val settings: InputSettings,
    val status: InputSettingsLoadStatus,
    val message: String? = null,
)

/**
 * Atomic persistence for [InputProfile] overrides.
 *
 * The caller supplies the complete user-file path, for example
 * `Path.of("saves", "input-profile.json")`; this class does not assume a global save directory.
 * Writes go to `<name>.tmp` first and are then moved with `ATOMIC_MOVE + REPLACE_EXISTING`, falling
 * back to a normal `REPLACE_EXISTING` move on filesystems where atomic moves are unavailable.
 *
 * A missing file is a normal first run. A corrupt file never destroys the in-memory defaults: load
 * reports [InputSettingsLoadStatus.INVALID] and returns [InputSettings] backed by the default map.
 */
class InputSettingsStore(
    private val path: Path,
) {
    init {
        require(path.fileName != null) { "Input settings path must name a file: $path" }
    }

    /** Loads the profile, or defaults on a missing/invalid file. */
    fun load(defaultConfig: InputMapConfig): InputSettings =
        loadResult(defaultConfig).settings

    /** Loads the profile and reports why defaults were used, if they were. */
    fun loadResult(defaultConfig: InputMapConfig): InputSettingsLoadResult {
        if (!Files.exists(path)) {
            return InputSettingsLoadResult(
                settings = InputSettings(defaultConfig),
                status = InputSettingsLoadStatus.MISSING,
            )
        }
        return try {
            val profile = InputProfile.fromJson(Files.readString(path, Charsets.UTF_8))
            val settings = InputSettings(defaultConfig, profile)
            // Force merge/map construction so unknown actions and context mismatches fail here.
            settings.map
            InputSettingsLoadResult(settings, InputSettingsLoadStatus.LOADED)
        } catch (e: Exception) {
            InputSettingsLoadResult(
                settings = InputSettings(defaultConfig),
                status = InputSettingsLoadStatus.INVALID,
                message = e.message,
            )
        }
    }

    /** Validates the merged settings and atomically writes their profile. */
    fun save(settings: InputSettings) {
        settings.map
        saveProfile(settings.profile)
    }

    /** Atomically writes [profile] without needing a default map. */
    fun saveProfile(profile: InputProfile) {
        val json = profile.toJson()
        path.parent?.let { Files.createDirectories(it) }
        val tmp = path.resolveSibling(path.fileName.toString() + ".tmp")
        try {
            Files.writeString(tmp, json, Charsets.UTF_8)
            try {
                Files.move(
                    tmp,
                    path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            try {
                Files.deleteIfExists(tmp)
            } catch (_: Exception) {
                // Keep the original failure; tmp cleanup is best-effort.
            }
            throw e
        }
    }

    /** Removes the user profile. Returns true when a file was deleted. */
    fun delete(): Boolean = Files.deleteIfExists(path)
}
