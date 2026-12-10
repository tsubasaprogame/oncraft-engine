package org.oncraft.migrate.godot

/** One `[node ...]` section from a `.tscn` file. */
internal data class SceneNode(
    val name: String,
    val type: String?,
    /** `parent="."` or `parent="Body/Hull"`; null on the scene root. */
    val parent: String?,
    /** Resource id from `instance=ExtResource("...")`, if the node instances a scene. */
    val instanceExtId: String?,
    val line: Int,
)

/** One `[ext_resource ...]` or `[sub_resource ...]` section. */
internal data class SceneResource(
    val id: String,
    val type: String,
    /** `res://` stripped path for external resources; null for sub resources. */
    val path: String?,
    val external: Boolean,
)

/** Parsed contents of one `.tscn` file. [path] is project-relative and uses `/`. */
internal data class ParsedScene(
    val path: String,
    val format: Int?,
    val loadSteps: Int?,
    val uid: String?,
    val nodes: List<SceneNode>,
    val resources: List<SceneResource>,
    /** Resolved `.gd`/`.cs` paths attached with `script = ExtResource(...)`, one entry per attachment. */
    val attachedScripts: List<String>,
    val warnings: List<SceneWarning>,
)

/**
 * Forgiving reader for the text `.tscn` scene format used by Godot 3.x and 4.x.
 *
 * It understands `[gd_scene ...]`, `[ext_resource ...]`, `[sub_resource ...]` and
 * `[node ...]` sections, quoted values with escapes, whitespace inside
 * `ExtResource( "1" )` calls and arbitrary property lines (multiline
 * `PackedStringArray`, `NodePath`, `Vector3`, dictionaries, …). Properties are
 * not evaluated: only `script = ExtResource(...)` is read, so unknown values
 * never affect the inventory.
 *
 * The parser is deliberately forgiving. Malformed input produces warnings and
 * the rest of the file is still inventoried; it never throws for bad text.
 */
internal object GodotSceneParser {
    private val SECTION_HEADER =
        Regex("""^\[(gd_scene|gd_resource|ext_resource|sub_resource|node|connection|editable)\b""")
    private val SCRIPT_PROPERTY = Regex("""^script\s*=\s*(.+)$""")
    private val EXT_RESOURCE_CALL = Regex("""ExtResource\s*\(\s*"?([^")\s]+)"?\s*\)""")
    private val SCRIPT_EXTENSIONS = setOf("gd", "cs")

    fun parse(text: String, path: String): ParsedScene {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val warnings = ArrayList<SceneWarning>()
        val nodes = ArrayList<SceneNode>()
        val resources = ArrayList<SceneResource>()
        val scriptResourceIds = ArrayList<Pair<String, Int>>()

        var format: Int? = null
        var loadSteps: Int? = null
        var uid: String? = null
        var sawSceneHeader = false

        var currentSection: String? = null
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trim()
            val lineNumber = index + 1
            if (trimmed.isEmpty() || trimmed.startsWith(";") || trimmed.startsWith("#")) {
                index += 1
                continue
            }

            if (trimmed.startsWith("[") && SECTION_HEADER.containsMatchIn(trimmed)) {
                val builder = StringBuilder(trimmed)
                var consumed = 1
                while (matchingBracket(builder.toString()) < 0 && index + consumed < lines.size) {
                    builder.append('\n').append(lines[index + consumed])
                    consumed += 1
                }
                val headerText = builder.toString()
                val close = matchingBracket(headerText)
                if (close < 0) {
                    if (SECTION_HEADER.containsMatchIn(headerText)) {
                        // An unterminated header means the rest of the file is unusable.
                        sawSceneHeader = sawSceneHeader || headerText.startsWith("[gd_scene")
                    }
                    warnings += SceneWarning(
                        file = path,
                        line = lineNumber,
                        code = SceneWarningCodes.MALFORMED_SCENE,
                        message = "Unterminated section header; the rest of the file was ignored",
                    )
                    break
                }

                val header = parseHeader(headerText.substring(1, close))
                currentSection = header.name
                when (header.name) {
                    "gd_scene" -> {
                        sawSceneHeader = true
                        format = parseInt(header.attributes["format"])
                        loadSteps = parseInt(header.attributes["load_steps"])
                        uid = header.attributes["uid"]?.takeIf { it.isNotBlank() }
                        if (format == null) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "gd_scene header has no numeric 'format'",
                            )
                        }
                    }

                    "ext_resource" -> {
                        val id = header.attributes["id"]?.takeIf { it.isNotBlank() }
                        val type = header.attributes["type"]?.takeIf { it.isNotBlank() }
                        val rawPath = header.attributes["path"]?.takeIf { it.isNotBlank() }
                        if (id == null) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "ext_resource has no 'id'; the resource was skipped",
                            )
                            index += consumed
                            continue
                        }
                        if (type == null) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "ext_resource '$id' has no 'type'; recorded as 'Unknown'",
                            )
                        }
                        if (rawPath == null) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "ext_resource '$id' has no 'path'; it is counted without an asset",
                            )
                        }
                        resources += SceneResource(
                            id = id,
                            type = type ?: UNKNOWN_RESOURCE_TYPE,
                            path = rawPath?.let(::relativeResPath),
                            external = true,
                        )
                    }

                    "sub_resource" -> {
                        val id = header.attributes["id"]?.takeIf { it.isNotBlank() }
                        val type = header.attributes["type"]?.takeIf { it.isNotBlank() }
                        if (id == null) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "sub_resource has no 'id'; the resource was skipped",
                            )
                            index += consumed
                            continue
                        }
                        if (type == null) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "sub_resource '$id' has no 'type'; recorded as 'Unknown'",
                            )
                        }
                        resources += SceneResource(
                            id = id,
                            type = type ?: UNKNOWN_RESOURCE_TYPE,
                            path = null,
                            external = false,
                        )
                    }

                    "node" -> {
                        val name = header.attributes["name"] ?: ""
                        if (name.isEmpty()) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "node has no 'name'; recorded as an empty name",
                            )
                        }
                        val type = header.attributes["type"]?.takeIf { it.isNotBlank() }
                        val instanceRaw = header.attributes["instance"]?.takeIf { it.isNotBlank() }
                        val instanceId = instanceRaw?.let {
                            EXT_RESOURCE_CALL.find(it)?.groupValues?.get(1)
                        }
                        if (instanceRaw != null && instanceId == null) {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "node '$name' has an 'instance' value that is not ExtResource(...); " +
                                    "the instance was not counted",
                            )
                        }
                        nodes += SceneNode(
                            name = name,
                            type = type,
                            parent = header.attributes["parent"]?.takeIf { it.isNotBlank() },
                            instanceExtId = instanceId,
                            line = lineNumber,
                        )
                    }

                    "gd_resource" -> warnings += SceneWarning(
                        file = path,
                        line = lineNumber,
                        code = SceneWarningCodes.MALFORMED_SCENE,
                        message = "gd_resource section found in a .tscn file; it was ignored",
                    )

                    else -> Unit
                }

                index += consumed
                continue
            }

            if (currentSection == "node") {
                val match = SCRIPT_PROPERTY.find(trimmed)
                if (match != null) {
                    val value = match.groupValues[1].trim()
                    if (value != "null") {
                        val id = EXT_RESOURCE_CALL.find(value)?.groupValues?.get(1)
                        if (id != null) {
                            scriptResourceIds += id to lineNumber
                        } else {
                            warnings += SceneWarning(
                                file = path,
                                line = lineNumber,
                                code = SceneWarningCodes.MALFORMED_SCENE,
                                message = "script property is not ExtResource(...); the script was not counted",
                            )
                        }
                    }
                }
            }
            index += 1
        }

        if (!sawSceneHeader) {
            warnings += SceneWarning(
                file = path,
                line = 1,
                code = SceneWarningCodes.MALFORMED_SCENE,
                message = "Missing [gd_scene] header; the file was parsed as a partial scene",
            )
        }

        val externalById = resources.filter { it.external }.associateBy { it.id }
        val attachedScripts = ArrayList<String>()
        for ((id, lineNumber) in scriptResourceIds) {
            val resource = externalById[id]
            if (resource == null) {
                warnings += SceneWarning(
                    file = path,
                    line = lineNumber,
                    code = SceneWarningCodes.UNRESOLVED_SCENE_REFERENCE,
                    message = "script references unknown ext_resource '$id'",
                )
                continue
            }
            val scriptPath = resource.path
            if (scriptPath == null) {
                warnings += SceneWarning(
                    file = path,
                    line = lineNumber,
                    code = SceneWarningCodes.UNRESOLVED_SCENE_REFERENCE,
                    message = "script resource '$id' has no res:// path",
                )
                continue
            }
            val extension = scriptPath.substringAfterLast('.', "").lowercase()
            if (extension in SCRIPT_EXTENSIONS) {
                attachedScripts += scriptPath
            } else {
                warnings += SceneWarning(
                    file = path,
                    line = lineNumber,
                    code = SceneWarningCodes.UNRESOLVED_SCENE_REFERENCE,
                    message = "script resource '$id' points to '$scriptPath', which is not .gd or .cs",
                )
            }
        }

        for (node in nodes) {
            val instanceId = node.instanceExtId ?: continue
            if (instanceId !in externalById) {
                warnings += SceneWarning(
                    file = path,
                    line = node.line,
                    code = SceneWarningCodes.UNRESOLVED_SCENE_REFERENCE,
                    message = "node '${node.name}' instances unknown ext_resource '$instanceId'",
                )
            }
        }

        return ParsedScene(
            path = path,
            format = format,
            loadSteps = loadSteps,
            uid = uid,
            nodes = nodes,
            resources = resources,
            attachedScripts = attachedScripts,
            warnings = warnings,
        )
    }

    private data class Header(
        val name: String,
        val attributes: Map<String, String>,
    )

    /**
     * Parses `gd_scene load_steps=5 format=3 uid="uid://abc"` style header
     * content. Values may be quoted strings or `ExtResource("1")` calls.
     */
    private fun parseHeader(content: String): Header {
        val attributes = LinkedHashMap<String, String>()
        var index = 0
        while (index < content.length && content[index].isWhitespace()) index += 1
        val nameStart = index
        while (index < content.length && !content[index].isWhitespace()) index += 1
        val name = content.substring(nameStart, index)

        while (index < content.length) {
            while (index < content.length && content[index].isWhitespace()) index += 1
            if (index >= content.length) break
            val keyStart = index
            while (index < content.length && content[index] != '=' && !content[index].isWhitespace()) {
                index += 1
            }
            val key = content.substring(keyStart, index)
            while (index < content.length && content[index].isWhitespace()) index += 1
            if (index >= content.length || content[index] != '=') {
                if (key.isNotEmpty()) attributes[key] = ""
                continue
            }
            index += 1
            while (index < content.length && content[index].isWhitespace()) index += 1
            if (index >= content.length) {
                attributes[key] = ""
                break
            }
            if (content[index] == '"') {
                val end = findStringEnd(content, index)
                if (end < 0) {
                    attributes[key] = GodotConfigFormat.unquote(content.substring(index))
                    index = content.length
                } else {
                    attributes[key] = GodotConfigFormat.unquote(content.substring(index, end + 1))
                    index = end + 1
                }
            } else {
                val valueStart = index
                var depth = 0
                var inString = false
                var escaped = false
                while (index < content.length) {
                    val ch = content[index]
                    if (inString) {
                        when {
                            escaped -> escaped = false
                            ch == '\\' -> escaped = true
                            ch == '"' -> inString = false
                        }
                        index += 1
                        continue
                    }
                    when {
                        ch == '"' -> {
                            inString = true
                            index += 1
                        }

                        ch == '(' || ch == '[' || ch == '{' -> {
                            depth += 1
                            index += 1
                        }

                        ch == ')' || ch == ']' || ch == '}' -> {
                            if (depth > 0) depth -= 1
                            index += 1
                        }

                        ch.isWhitespace() && depth == 0 -> break
                        else -> index += 1
                    }
                }
                attributes[key] = content.substring(valueStart, index)
            }
        }
        return Header(name, attributes)
    }

    /** Index of the `]` matching the first `[`, ignoring brackets inside strings. */
    private fun matchingBracket(text: String): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in text.indices) {
            val ch = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '[' -> depth += 1
                ']' -> {
                    depth -= 1
                    if (depth == 0) return index
                }
            }
        }
        return -1
    }

    private fun findStringEnd(text: String, start: Int): Int {
        var index = start + 1
        while (index < text.length) {
            when (text[index]) {
                '\\' -> index += 2
                '"' -> return index
                else -> index += 1
            }
        }
        return -1
    }

    private fun parseInt(raw: String?): Int? = raw?.trim()?.toIntOrNull()

    /** Converts `res://models/ship.glb` to `models/ship.glb`; other schemes are dropped. */
    private fun relativeResPath(raw: String): String? {
        if (!raw.startsWith("res://")) return null
        return raw.removePrefix("res://").trimStart('/')
    }

    private const val UNKNOWN_RESOURCE_TYPE = "Unknown"
}
