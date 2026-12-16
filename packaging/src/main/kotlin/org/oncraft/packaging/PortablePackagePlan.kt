package org.oncraft.packaging

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

/** Entry plan for one portable package: the root folder name and every file inside it. */
data class PackagePlan(val rootName: String, val entries: List<ArchiveEntry>)

/**
 * Translates build outputs into archive entries. This is the only place that knows where the
 * race-demo distribution, the bundled runtime and the native executable live, which keeps
 * [PackagingCli] small and lets tests exercise layout rules with synthetic inputs.
 */
object PortablePackagePlan {
    private val OS_JUNK = setOf(".DS_Store", "Thumbs.db", "desktop.ini")

    fun create(
        version: String,
        raceDemoInstall: Path,
        nativeExe: Path,
        preset: Path,
        runtimeImage: Path,
    ): PackagePlan {
        require(Files.isDirectory(raceDemoInstall)) {
            "race-demo install directory is missing: $raceDemoInstall (run :race-demo:installDist)"
        }
        val appEntries = appDistributionEntries(raceDemoInstall)
        require(appEntries.any { it.path == "${PortableLayout.APP_DIR}/bin/race-demo.bat" }) {
            "race-demo install directory has no bin/race-demo.bat: $raceDemoInstall"
        }
        require(appEntries.any { it.path.startsWith("${PortableLayout.APP_DIR}/lib/") && it.path.endsWith(".jar") }) {
            "race-demo install directory has no lib/*.jar: $raceDemoInstall"
        }
        require(Files.isRegularFile(nativeExe)) {
            "oncraft-native.exe is missing: $nativeExe (run :packaging:cargoBuildNative)"
        }
        require(Files.isRegularFile(preset)) { "Vehicle preset is missing: $preset" }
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

        val generated = listOf(
            ArchiveEntry(PortableLayout.README, ByteContent(PortableReadme.render(version).toByteArray(StandardCharsets.UTF_8))),
            ArchiveEntry(PortableLayout.LAUNCHER, ByteContent(PortableLauncher.playForzaBat().toByteArray(StandardCharsets.UTF_8))),
            ArchiveEntry(PortableLayout.LAUNCHER_SCRIPT, ByteContent(PortableLauncher.startScript().toByteArray(StandardCharsets.UTF_8))),
            ArchiveEntry(PortableLayout.PRESET, FileContent(preset)),
            ArchiveEntry(PortableLayout.NATIVE_EXE, FileContent(nativeExe)),
            ArchiveEntry(
                PortableLayout.RUNTIME_NOTICE_SUMMARY,
                ByteContent(PortableRuntimeNotice.render().toByteArray(StandardCharsets.UTF_8)),
            ),
        )
        return PackagePlan(
            rootName = PortableLayout.rootName(version),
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
