package org.oncraft.packaging

internal fun parseOptions(args: Array<String>): Map<String, String> {
    val options = LinkedHashMap<String, String>()
    var index = 0
    while (index < args.size) {
        val name = args[index]
        require(name.startsWith("--")) { "Unexpected argument: $name" }
        require(index + 1 < args.size) { "Missing value for $name" }
        val key = name.removePrefix("--")
        require(options.put(key, args[index + 1]) == null) { "Duplicate option: $name" }
        index += 2
    }
    return options
}

internal fun requireOption(options: Map<String, String>, name: String): String {
    val value = options[name]
    require(!value.isNullOrBlank()) { "Missing required option --$name" }
    return value
}
