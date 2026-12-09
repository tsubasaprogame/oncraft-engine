package org.oncraft.packaging

/**
 * `manifest.sha256` is a plain-text list of `<sha256>  <path>` lines, one per packaged file,
 * sorted by path. The format matches `sha256sum` output (two spaces) so it can be verified with
 * `sha256sum -c manifest.sha256` from the extracted directory.
 *
 * The manifest never lists itself: it is generated after every other entry is hashed.
 */
object PortableManifest {
    private val HASH_PATTERN = Regex("[0-9a-f]{64}")
    private const val SEPARATOR = "  "

    fun render(hashesByPath: Map<String, String>): String {
        val sorted = hashesByPath.toSortedMap()
        return buildString {
            for ((path, hash) in sorted) {
                require(HASH_PATTERN.matches(hash)) { "Not a lowercase SHA-256 hash for '$path': $hash" }
                require(path.isNotBlank()) { "Manifest path must not be blank" }
                append(hash).append(SEPARATOR).append(path).append('\n')
            }
        }
    }

    fun parse(text: String): List<ManifestLine> =
        text.lineSequence()
            .filter { it.isNotBlank() }
            .map { line ->
                val split = line.split(SEPARATOR, limit = 2)
                require(split.size == 2 && HASH_PATTERN.matches(split[0])) {
                    "Malformed manifest line: $line"
                }
                ManifestLine(split[0], split[1])
            }
            .toList()

    data class ManifestLine(val hash: String, val path: String)
}
