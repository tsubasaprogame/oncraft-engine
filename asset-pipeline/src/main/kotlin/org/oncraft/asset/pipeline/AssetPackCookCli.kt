package org.oncraft.asset.pipeline

import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Offline CLI: прожечь cooked-каталог и manifest в один `.ocpk`.
 *
 * ```text
 * java ... AssetPackCookCli \
 *   --manifest cooked/manifest.json \
 *   --source cooked \
 *   --output build/assets.ocpk \
 *   [--json build/assets.ocpk.json]
 * ```
 *
 * Gradle-задача `:asset-pipeline:generateAssetPackFixture` использует тот же
 * main для committed cross-language fixture.
 */
object AssetPackCookCli {

    @JvmStatic
    fun main(args: Array<String>) {
        val options = try {
            parse(args)
        } catch (error: IllegalArgumentException) {
            System.err.println("error: ${error.message}")
            printUsage()
            exitProcess(2)
        }
        if (options == null) {
            printUsage()
            return
        }
        try {
            val result = AssetPackCooker.cook(
                manifestFile = options.manifest,
                cookedRoot = options.source,
                output = options.output,
            )
            options.json?.let { jsonPath ->
                val reader = AssetPackReader.open(result.output)
                try {
                    AssetPackJson.write(
                        jsonPath,
                        AssetPackDescription.from(reader, result.fileSha256),
                    )
                } finally {
                    reader.close()
                }
            }
            println(
                "packed ${result.entries.size} assets into ${result.output} " +
                    "(${result.fileSize} bytes, sha256 ${result.fileSha256})",
            )
        } catch (error: AssetPackException) {
            System.err.println("error: ${error.message}")
            exitProcess(1)
        }
    }

    /** `null` означает `--help`; отсутствующие обязательные аргументы — ошибка. */
    private fun parse(args: Array<String>): Options? {
        var manifest: Path? = null
        var source: Path? = null
        var output: Path? = null
        var json: Path? = null
        var index = 0
        while (index < args.size) {
            when (val arg = args[index]) {
                "--manifest" -> manifest = pathArgument(args, ++index, arg)
                "--source" -> source = pathArgument(args, ++index, arg)
                "--output" -> output = pathArgument(args, ++index, arg)
                "--json" -> json = pathArgument(args, ++index, arg)
                "--help", "-h" -> return null
                else -> throw IllegalArgumentException("unknown argument '$arg'")
            }
            index++
        }
        return Options(
            manifest = requireNotNull(manifest) { "--manifest is required" },
            source = requireNotNull(source) { "--source is required" },
            output = requireNotNull(output) { "--output is required" },
            json = json,
        )
    }

    private fun pathArgument(args: Array<String>, index: Int, name: String): Path {
        if (index >= args.size) throw IllegalArgumentException("$name needs a value")
        return Path.of(args[index])
    }

    private fun printUsage() {
        println(
            "Usage: AssetPackCookCli --manifest <manifest.json> --source <cooked-dir> " +
                "--output <pack.ocpk> [--json <description.json>]",
        )
    }

    private data class Options(
        val manifest: Path,
        val source: Path,
        val output: Path,
        val json: Path?,
    )
}
