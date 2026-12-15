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
            - A self-contained OpenJDK runtime is bundled in runtime\ and used
              through runtime\bin\java.exe. See licenses\OPENJDK-RUNTIME-NOTICE.txt
              and runtime\legal\ for the GPLv2 with Classpath Exception notices.
              If runtime\ is removed, the launcher falls back to a system JDK 17+
              from JAVA_HOME, PATH or the usual JDK install locations.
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
                runtime\                             bundled OpenJDK runtime image
                oncraft-native.exe                   Rust/wgpu native client
                config\forza-superbee.preset.json    vehicle preset
                licenses\OPENJDK-RUNTIME-NOTICE.txt  bundled runtime license notice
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
            The bundled runtime image is generated from the host JDK; use the same
            JDK build to reproduce its contents byte for byte.

            Limitations
            -----------
            - Windows x86-64 only (Jolt JNI and the native client are not portable).
            - The bundled runtime is an unmodified OpenJDK image under GPLv2 with
              Classpath Exception; it is a scoped exception and is not part of the
              Apache-2.0 OnCraft code. See licenses\OPENJDK-RUNTIME-NOTICE.txt.
            - One local player, loopback transport only; not multiplayer.
            - No save/load, menus, HUD or audio assets are included.
        """.trimIndent()
        return windowsLines(text)
    }
}
