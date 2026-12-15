package org.oncraft.packaging

import java.time.LocalDateTime

/**
 * Canonical layout of the portable Windows x86-64 package.
 *
 * Paths are relative to the single top-level directory inside the zip. Keeping them in one
 * place lets tests, the packager and the documentation agree without string duplication.
 */
object PortableLayout {
    const val ROOT_NAME_PREFIX = "oncraft-race-demo"
    const val TARGET_SUFFIX = "windows-x64"

    const val README = "README.txt"
    const val LAUNCHER = "play-forza.bat"
    const val LAUNCHER_SCRIPT = "scripts/Start-OnCraftPortable.ps1"
    const val MANIFEST = "manifest.sha256"
    const val NATIVE_EXE = "oncraft-native.exe"
    const val PRESET = "config/forza-superbee.preset.json"
    const val APP_DIR = "app"
    const val RUNTIME_DIR = "runtime"
    const val RUNTIME_JAVA = "runtime/bin/java.exe"
    const val RUNTIME_LICENSE = "runtime/legal/java.base/LICENSE"
    const val RUNTIME_NOTICE = "runtime/NOTICE"
    const val RUNTIME_NOTICE_SUMMARY = "licenses/OPENJDK-RUNTIME-NOTICE.txt"

    /**
     * Fixed DOS timestamp for every entry (the earliest value the ZIP format can represent).
     * `ZipEntry.setTimeLocal` writes it directly, so the archive does not depend on the host
     * time zone.
     */
    val PACKAGED_TIMESTAMP: LocalDateTime = LocalDateTime.of(1980, 1, 1, 0, 0, 0)

    fun rootName(version: String): String {
        require(version.isNotBlank()) { "Package version must not be blank" }
        return "$ROOT_NAME_PREFIX-$version-$TARGET_SUFFIX"
    }
}
