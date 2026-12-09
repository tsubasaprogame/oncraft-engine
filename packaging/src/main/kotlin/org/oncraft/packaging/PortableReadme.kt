package org.oncraft.packaging

/**
 * Generates the `README.txt` shipped in the portable package.
 *
 * The text is generated in Kotlin (not copied from a repository document) so the version,
 * launcher names and bundled preset cannot drift from [PortableLayout].
 */
object PortableReadme {
    fun render(version: String): String {
        require(version.isNotBlank()) { "Package version must not be blank" }
        val text = """
            OnCraft race demo - Forza Super Bee edition
            ===========================================

            Portable Windows x86-64 package, version $version.

            Requirements
            ------------
            - Windows 10 or 11 on x86-64.
            - A JDK 17 or newer. No Java runtime is bundled: set JAVA_HOME or put
              java.exe on PATH. The launcher also scans the usual JDK install
              locations under Program Files and %LOCALAPPDATA%\Java.
            - A GPU driver that exposes DX12, Vulkan or OpenGL through wgpu.
            - The Jolt physics DLL is extracted from the bundled jolt-jni jar on
              first run; no separate install is required.

            Start
            -----
            Double-click play-forza.bat or run it from a console:

                play-forza.bat

            The launcher starts the Kotlin race simulation on loopback port
            4747, waits for the listener, then opens the native wgpu window with
            --race. Closing the window stops the simulation.

            Useful switches (forwarded to Start-OnCraftPortable.ps1):

                play-forza.bat -SmokeTest          headless protocol smoke test
                play-forza.bat -Port 4750          use another loopback port
                play-forza.bat -Backend gl         force a wgpu backend
                play-forza.bat -Adapter warp       force the DX12 WARP adapter
                play-forza.bat -NoVsync            disable vertical sync
                play-forza.bat -NoAudio            do not open an audio device
                play-forza.bat -Preset <file>      use another vehicle preset

            Logs are written to .run\logs\<timestamp>-<pid>\ next to this file.

            Controls
            --------
                W           Throttle forward
                S           Throttle reverse / brake
                A / D       Steer left / right
                Space       Handbrake
                R           Reset the car to the start pose

            The keys only act while the native window is focused.

            What the demo is
            ----------------
            A flat test track with box walls, obstacles and checkpoint pads, driven
            by Jolt at a fixed 60 Hz. Snapshots are published at 30 Hz over the
            existing loopback render protocol; the native client draws a chase
            camera. There is no car model, lap timer, HUD, AI or multiplayer, and
            race state is not saved.

            Bundled preset
            --------------
            config\forza-superbee.preset.json is derived from Forza Horizon
            telemetry for a 1970 Dodge Super Bee: approximately 942 hp, 1133 Nm,
            8000 rpm, a 1720 kg mass and a six-speed gearbox. Mass and drag were
            manually corrected because the telemetry fit was ill-conditioned; the
            preset records confidence values and warnings for every estimate.

            Package layout
            --------------
                play-forza.bat                       launcher
                scripts\Start-OnCraftPortable.ps1    launcher implementation
                app\bin\, app\lib\                   race-demo distribution and jars
                oncraft-native.exe                   Rust/wgpu native client
                config\forza-superbee.preset.json    vehicle preset
                manifest.sha256                      hashes of every packaged file

            Integrity
            ---------
            manifest.sha256 contains "<sha256>  <path>" lines sorted by path for
            every packaged file (it does not list itself). Verify from this folder
            with Git for Windows:

                sha256sum -c manifest.sha256

            Determinism
            -----------
            The archive is built with sorted entries, a fixed 1980-01-01 DOS
            timestamp and a fixed DEFLATE level. The file set, manifest and entry
            metadata are reproducible; the compressed byte stream still depends on
            the zlib implementation of the JDK that produced the archive, so
            compare extracted contents rather than raw zip bytes across JDKs.

            Limitations
            -----------
            - Windows x86-64 only (Jolt JNI and the native client are not portable).
            - The package uses a JDK from the host; it is not a bundled runtime.
            - One local player, loopback transport only; not multiplayer.
            - No save/load, menus, HUD or audio assets are included.
        """.trimIndent()
        return text.replace("\r\n", "\n")
            .replace('\r', '\n')
            .trimEnd('\n')
            .replace("\n", "\r\n") + "\r\n"
    }
}
