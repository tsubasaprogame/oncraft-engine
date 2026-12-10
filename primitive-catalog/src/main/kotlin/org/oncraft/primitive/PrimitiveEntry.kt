package org.oncraft.primitive

/**
 * Одна запись сгенерированного каталога.
 *
 * Живёт в `:primitive-catalog`, а не в процессоре: каталог читают
 * потребители (LLM-промт, валидатор), а процессор — только пишет.
 *
 * Аннотация `@PrimitiveDoc` живёт в этом же модуле.
 */
data class PrimitiveEntry(
    val kind: String,
    val name: String,
    val summary: String,
    val params: List<String>,
)
