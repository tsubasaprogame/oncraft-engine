plugins {
    alias(libs.plugins.kotlin.jvm)
}

/**
 * ACTIVITY Фаза 1: каталог примитивов (PrimitiveEntry + GeneratedPrimitiveCatalog).
 *
 * Зависит от `:primitive-annotation` (аннотация), но сам **без KSP**:
 * аннотацию видят авторы примитивов напрямую, а процессор живёт отдельно.
 */
dependencies {
    api(project(":primitive-annotation"))
    testImplementation(libs.kotlin.test)
}
