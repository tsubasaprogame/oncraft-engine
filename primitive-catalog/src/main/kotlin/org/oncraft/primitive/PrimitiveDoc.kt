package org.oncraft.primitive

/**
 * ACTIVITY Фаза 1: пометка квестового примитива для каталога.
 *
 * ## Зачем
 *
 * Каталог нужен LLM (TD-BACKLOG-LLM-GM): чтобы генерировать валидные
 * квесты, модель должна знать, какие примитивы существуют и что они
 * принимают. Раньше список пришлось бы поддерживать руками — и он бы
 * разошёлся с кодом при первом же добавлении.
 *
 * Процессор `:primitive-catalog-ksp` собирает все помеченные функции
 * в `PrimitiveCatalog.entries` на этапе компиляции.
 *
 * ## Почему `RetentionPolicy.SOURCE`
 *
 * Каталог не нужен в рантайме — он читается один раз при сборке промта.
 * `SOURCE` не попадает в class-файлы, то есть не влияет на размер
 * дистрибутива и не требует рефлексии.
 *
 * ## Почему параметры описаны строками, а не типами
 *
 * Процессор видит только сигнатуру. Описать `params` как `Array<String>`
 * с форматом `"name: описание"` проще, чем вводить вложенную аннотацию
 * `@PrimitiveParam` — для LLM-промта важен текст, а не структура.
 *
 * @param kind категория примитива: `condition`, `action`, `choice`
 * @param summary одно предложение — что делает примитив
 * @param params описания параметров в формате `"name: что значит"`
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
@MustBeDocumented
annotation class PrimitiveDoc(
    val kind: String,
    val summary: String,
    val params: Array<String> = [],
)

/**
 * Одна запись сгенерированного каталога.
 *
 * Живёт в `:primitive-catalog`, а не в процессоре: каталог читают
 * потребители (LLM-промт, валидатор), а процессор — только пишет.
 */
data class PrimitiveEntry(
    val kind: String,
    val name: String,
    val summary: String,
    val params: List<String>,
)
