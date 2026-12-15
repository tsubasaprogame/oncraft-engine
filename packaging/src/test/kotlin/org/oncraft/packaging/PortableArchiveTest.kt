package org.oncraft.packaging

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortableArchiveTest {
    @Test
    fun `archive contains exactly the planned entries and no build leftovers`(@TempDir temp: Path) {
        val plan = packagePlan(temp)

        val result = PortableArchive.build(plan.rootName, plan.entries, temp.resolve("dist/game.zip"))

        ZipFile(result.path.toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            val expected = (plan.entries.map { it.path } + PortableLayout.MANIFEST)
                .sorted()
                .map { "${plan.rootName}/$it" }
            assertEquals(expected, names)
            assertTrue(names.none { it.endsWith("/") }, "Directory entries must not be written: $names")
            assertTrue(names.none { it.contains("build/") || it.contains(".tmp") || it.contains("Thumbs.db") })
        }
    }

    @Test
    fun `manifest hashes match actual bytes and are sorted by path`(@TempDir temp: Path) {
        val plan = packagePlan(temp)
        val result = PortableArchive.build(plan.rootName, plan.entries, temp.resolve("dist/game.zip"))

        assertEquals(plan.entries.map { it.path }.sorted(), result.entries.filter { it != PortableLayout.MANIFEST })

        ZipFile(result.path.toFile()).use { zip ->
            val manifestEntry = zip.getEntry("${plan.rootName}/${PortableLayout.MANIFEST}")
            val manifestText = zip.getInputStream(manifestEntry).use { it.readBytes().toString(StandardCharsets.UTF_8) }
            val lines = PortableManifest.parse(manifestText)
            assertEquals(lines.map { it.path }.sorted(), lines.map { it.path }, "Manifest lines must be sorted by path")

            val listed = lines
            assertEquals(plan.entries.map { it.path }.sorted(), listed.map { it.path })
            for (line in listed) {
                val entry = zip.getEntry("${plan.rootName}/${line.path}")
                assertTrue(entry != null, "Manifest lists a missing entry: ${line.path}")
                val actual = zip.getInputStream(entry).use { Sha256.of(it) }
                assertEquals(actual, line.hash, "Hash mismatch for ${line.path}")
            }
        }
    }

    @Test
    fun `archive includes bundled runtime and GPL notice with hashes`(@TempDir temp: Path) {
        val plan = packagePlan(temp)
        val result = PortableArchive.build(plan.rootName, plan.entries, temp.resolve("dist/game.zip"))

        ZipFile(result.path.toFile()).use { zip ->
            val root = plan.rootName
            val notice = zip.getInputStream(zip.getEntry("$root/${PortableLayout.RUNTIME_NOTICE_SUMMARY}"))
                .use { it.readBytes().toString(StandardCharsets.UTF_8) }
            assertTrue(notice.contains("GNU General Public License"), notice)
            assertTrue(notice.contains("Classpath Exception"), notice)
            val license = zip.getInputStream(zip.getEntry("$root/${PortableLayout.RUNTIME_LICENSE}"))
                .use { it.readBytes().toString(StandardCharsets.UTF_8) }
            assertTrue(license.contains("GENERAL PUBLIC LICENSE"), license)
            assertTrue(zip.getEntry("$root/${PortableLayout.RUNTIME_JAVA}") != null)
            assertTrue(zip.getEntry("$root/${PortableLayout.RUNTIME_NOTICE}") != null)
            val manifest = zip.getInputStream(zip.getEntry("$root/${PortableLayout.MANIFEST}"))
                .use { it.readBytes().toString(StandardCharsets.UTF_8) }
            val manifestPaths = PortableManifest.parse(manifest).map { it.path }.toSet()
            assertTrue(PortableLayout.RUNTIME_JAVA in manifestPaths)
            assertTrue(PortableLayout.RUNTIME_LICENSE in manifestPaths)
            assertTrue(PortableLayout.RUNTIME_NOTICE_SUMMARY in manifestPaths)
        }
    }

    @Test
    fun `same inputs produce identical archive bytes`(@TempDir temp: Path) {
        val plan = packagePlan(temp)
        val first = temp.resolve("dist/first.zip")
        val second = temp.resolve("dist/second.zip")

        PortableArchive.build(plan.rootName, plan.entries, first)
        PortableArchive.build(plan.rootName, plan.entries, second)

        assertTrue(
            Files.readAllBytes(first).contentEquals(Files.readAllBytes(second)),
            "Two builds from the same inputs must be byte-identical",
        )
    }

    @Test
    fun `every entry carries the fixed 1980-01-01 timestamp`(@TempDir temp: Path) {
        val plan = packagePlan(temp)
        val result = PortableArchive.build(plan.rootName, plan.entries, temp.resolve("dist/game.zip"))

        ZipFile(result.path.toFile()).use { zip ->
            zip.entries().asSequence().forEach { entry ->
                assertEquals(
                    LocalDateTime.of(1980, 1, 1, 0, 0, 0),
                    entry.getTimeLocal(),
                    "Unexpected timestamp for ${entry.name}",
                )
            }
        }
    }

    @Test
    fun `duplicate entry names are rejected`(@TempDir temp: Path) {
        val entries = listOf(
            ArchiveEntry("app/lib/a.jar", ByteContent(byteArrayOf(1))),
            ArchiveEntry("app/lib/a.jar", ByteContent(byteArrayOf(2))),
        )

        val error = assertFailsWith<IllegalArgumentException> {
            PortableArchive.build("root", entries, temp.resolve("out.zip"))
        }
        assertTrue(error.message!!.contains("Duplicate archive entry"), error.message)
        assertFalse(Files.exists(temp.resolve("out.zip")), "A rejected archive must not be written")
    }

    @Test
    fun `duplicate entry names differing only by case are rejected`(@TempDir temp: Path) {
        val entries = listOf(
            ArchiveEntry("app/lib/Race-Demo.jar", ByteContent(byteArrayOf(1))),
            ArchiveEntry("app/lib/race-demo.jar", ByteContent(byteArrayOf(2))),
        )

        assertFailsWith<IllegalArgumentException> {
            PortableArchive.build("root", entries, temp.resolve("out.zip"))
        }
    }

    @Test
    fun `caller cannot supply the generated manifest`(@TempDir temp: Path) {
        val entries = listOf(ArchiveEntry(PortableLayout.MANIFEST, ByteContent(byteArrayOf(1))))

        assertFailsWith<IllegalArgumentException> {
            PortableArchive.build("root", entries, temp.resolve("out.zip"))
        }
    }

    @Test
    fun `unsafe and absolute entry paths are rejected`(@TempDir temp: Path) {
        for (unsafe in listOf("../evil.txt", "app/../../evil.txt", "/etc/passwd", "C:\\Windows\\evil.dll")) {
            assertFailsWith<IllegalArgumentException>("Path should be rejected: $unsafe") {
                PortableArchive.build(
                    "root",
                    listOf(ArchiveEntry(unsafe, ByteContent(byteArrayOf(1)))),
                    temp.resolve("out.zip"),
                )
            }
        }
    }

    @Test
    fun `manifest render and parse round-trip`() {
        val hash = Sha256.of("payload".toByteArray(StandardCharsets.UTF_8))
        val text = PortableManifest.render(mapOf("b.txt" to hash, "a.txt" to hash))

        assertEquals(listOf("a.txt", "b.txt"), PortableManifest.parse(text).map { it.path })
        assertTrue(text.startsWith("$hash  a.txt\n"))
    }

    private fun packagePlan(temp: Path): PackagePlan {
        val install = temp.resolve("install/race-demo")
        Files.createDirectories(install.resolve("bin"))
        Files.createDirectories(install.resolve("lib"))
        Files.createDirectories(install.resolve("lib/nested"))
        Files.writeString(install.resolve("bin/race-demo.bat"), "@echo off\r\n")
        Files.writeString(install.resolve("bin/race-demo"), "#!/bin/sh\n")
        Files.writeString(install.resolve("lib/race-demo.jar"), "race-demo-jar")
        Files.writeString(install.resolve("lib/kotlin-stdlib.jar"), "kotlin-jar")
        Files.writeString(install.resolve("lib/nested/resource.txt"), "resource")

        val runtime = temp.resolve("runtime-image")
        Files.createDirectories(runtime.resolve("bin"))
        Files.createDirectories(runtime.resolve("legal/java.base"))
        Files.createDirectories(runtime.resolve("lib"))
        Files.writeString(runtime.resolve("bin/java.exe"), "fake-java")
        Files.writeString(runtime.resolve("lib/modules"), "fake-modules")
        Files.writeString(runtime.resolve("release"), "JAVA_VERSION=\"21.0.12.1\"\n")
        Files.writeString(runtime.resolve("legal/java.base/LICENSE"), "THE GNU GENERAL PUBLIC LICENSE Version 2")
        Files.writeString(runtime.resolve("NOTICE"), "Notices for Eclipse Temurin")

        val nativeExe = temp.resolve("oncraft-native.exe")
        Files.write(nativeExe, ByteArray(4096) { (it % 251).toByte() })
        val preset = temp.resolve("forza-superbee.preset.json")
        Files.writeString(preset, """{"schemaVersion":1}""")

        return PortablePackagePlan.create(
            version = "0.1.0-SNAPSHOT",
            raceDemoInstall = install,
            nativeExe = nativeExe,
            preset = preset,
            runtimeImage = runtime,
        )
    }
}
