package org.oncraft.input

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue

/**
 * Canonical Jackson reader/writer for [InputMapConfig].
 *
 * The mapper is strict about unknown fields and the writer always canonicalizes contexts, actions
 * and bindings before serializing. Consequently the same logical map produces identical JSON bytes
 * on every platform and JVM run. No clock, random source or hash iteration is involved.
 */
object InputMapJson {
    internal val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)

    private val prettyPrinter: DefaultPrettyPrinter = DefaultPrettyPrinter()
        .withArrayIndenter(DefaultIndenter("  ", "\n"))
        .withObjectIndenter(DefaultIndenter("  ", "\n"))

    /** Parses and validates JSON. Unknown fields fail instead of being ignored. */
    fun read(json: String): InputMapConfig {
        val parsed = try {
            mapper.readValue<InputMapConfig>(json)
        } catch (e: InputException) {
            throw e
        } catch (e: Exception) {
            inputFailure(
                InputErrorCode.INVALID_CONFIG,
                "Cannot parse input map JSON: ${e.message}",
                e,
            )
        }
        return parsed.canonicalized().validate()
    }

    /** Serializes a validated, canonically ordered [InputMapConfig]. */
    fun write(config: InputMapConfig): String {
        val canonical = config.canonicalized().validate()
        return writeValue(canonical)
    }

    /** Shared deterministic pretty writer for canonical config/profile documents. */
    internal fun writeValue(value: Any): String =
        mapper.writer(prettyPrinter).writeValueAsString(value) + "\n"
}
