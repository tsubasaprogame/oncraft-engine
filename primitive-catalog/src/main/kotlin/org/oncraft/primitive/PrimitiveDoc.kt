package org.oncraft.primitive

import org.oncraft.primitive.PrimitiveDoc

/**
 * Одна запись сгенерированного каталога.
 *
 * Живёт в `:primitive-catalog`, а не в процессоре: каталог читают
 * потребители (LLM-промт, валидатор), а процессор — только пишет.
 *
 * Аннотация `@PrimitiveDoc` живёт в `:primitive-annotation`.
 */
data class PrimitiveEntry(
    val kind: String,
    val name: String,
    val summary: String,
    val params: List<String>,
)
