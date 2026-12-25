package org.oncraft.packaging

import java.nio.file.Path

/**
 * Describes one portable desktop package. Defaults match the existing race-demo package
 * so current callers/tests stay unchanged.
 */
data class PortablePackageSpec(
    val rootPrefix: String = "oncraft-race-demo",
    val launcherBat: String = "play-forza.bat",
    val launcherScript: String = "scripts/Start-OnCraftPortable.ps1",
    val presetArchivePath: String = "config/forza-superbee.preset.json",
    val appBatRelativePath: String = "bin/race-demo.bat",
    val readme: (String) -> String = { PortableReadme.render(it) },
    val launcherBatContent: () -> String = { PortableLauncher.playForzaBat() },
    val launcherScriptContent: () -> String = { PortableLauncher.startScript() },
) {
    fun rootName(version: String): String {
        require(version.isNotBlank()) { "Package version must not be blank" }
        return "$rootPrefix-$version-${PortableLayout.TARGET_SUFFIX}"
    }
}
