package org.oncraft.packaging

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

/** Entry plan for one portable package: the root folder name and every file inside it. */
data class PackagePlan(val rootName: String, val entries: List<ArchiveEntry>)

/**
 * Translates build outputs into archive entries. The default spec preserves the existing
 * race-demo package; callers can pass a custom [PortablePackageSpec] for other demos/games.
 */
object PortablePackagePlan {
    private val OS_JUNK = setOf(".DS_Store", "Thumbs.db", "desktop.ini")

    fun create(
        version: String,
        raceDemoInstall: Path,
        nativeExe: Path,
        preset: Path,
        runtimeImage: Path,
    ): PackagePlan = create(
        spec = PortablePackageSpec(),
        version = version,
        appInstall = raceDemoInstall,
        nativeExe = nativeExe,
        preset = preset,
        runtimeImage = runtimeImage,
    )

    fun create(
        spec: PortablePackageSpec,
        version: String,
        appInstall: Path,
        nativeExe: Path,
        preset: Path?,
        runtimeImage: Path,
    ): PackagePlan {
        require(Files.isDirectory(appInstall)) {
            "app install directory is missing: $appInstall (run the app installDist task)"
        }
        val appEntries = appDistributionEntries(appInstall)
        require(appEntries.any { it.path == "${PortableLayout.APP_DIR}/${spec.appBatRelativePath}" }) {
            "app install directory has no ${spec.appBatRelativePath}: $appInstall"
        }
        require(appEntries.any { it.path.startsWith("${PortableLayout.APP_DIR}/lib/") && it.path.endsWith(".jar") }) {
            "app install directory has no lib/*.jar: $appInstall"
        }
        require(Files.isRegularFile(nativeExe)) {
            "oncraft-native.exe is missing: $nativeExe (run :packaging:cargoBuildNative)"
        }
        if (preset != null) {
            require(Files.isRegularFile(preset)) { "Preset is missing: $preset" }
        }
        require(Files.isDirectory(runtimeImage)) {
            "bundled Java runtime image is missing: $runtimeImage (run :packaging:buildRuntimeImage)"
        }
        val runtimeEntries = runtimeImageEntries(runtimeImage)
        require(runtimeEntries.any { it.path == PortableLayout.RUNTIME_JAVA }) {
            "runtime image has no bin/java.exe: $runtimeImage"
        }
        require(runtimeEntries.any { it.path == PortableLayout.RUNTIME_LICENSE }) {
            "runtime image has no legal/java.base/LICENSE: $runtimeImage"
        }

        val generated = buildList {
            add(ArchiveEntry(PortableLayout.README, ByteContent(spec.readme(version).toByteArray(StandardCharsets.UTF_8))))
            add(ArchiveEntry(spec.launcherBat, ByteContent(spec.launcherBatContent().toByteArray(StandardCharsets.UTF_8))))
            add(ArchiveEntry(spec.launcherScript, ByteContent(spec.launcherScriptContent().toByteArray(StandardCharsets.UTF_8))))
            if (preset != null) add(ArchiveEntry(spec.presetArchivePath, FileContent(preset)))
            add(ArchiveEntry(PortableLayout.NATIVE_EXE, FileContent(nativeExe)))
            add(
                ArchiveEntry(
                    PortableLayout.RUNTIME_NOTICE_SUMMARY,
                    ByteContent(PortableRuntimeNotice.render().toByteArray(StandardCharsets.UTF_8)),
                ),
            )
        }
        return PackagePlan(
            rootName = spec.rootName(version),
            entries = (appEntries + runtimeEntries + generated).sortedBy { it.path },
        )
    }

    /** Every regular file under the Gradle distribution, addressed under `app/`. */
    fun appDistributionEntries(installDir: Path): List<ArchiveEntry> =
        directoryEntries(installDir, PortableLayout.APP_DIR)

    /** Every regular file of the jlink image, addressed under `runtime/`. */
    fun runtimeImageEntries(runtimeDir: Path): List<ArchiveEntry> =
        directoryEntries(runtimeDir, PortableLayout.RUNTIME_DIR)

    private fun directoryEntries(directory: Path, archivePrefix: String): List<ArchiveEntry> {
        require(Files.isDirectory(directory)) { "Not a directory: $directory" }
        Files.walk(directory).use { stream ->
            return stream
                .filter { Files.isRegularFile(it) && it.fileName.toString() !in OS_JUNK }
                .map { file ->
                    val relative = directory.relativize(file).toString().replace('\\', '/')
                    ArchiveEntry("$archivePrefix/$relative", FileContent(file))
                }
                .sorted(Comparator.comparing(ArchiveEntry::path))
                .toList()
        }
    }
}
