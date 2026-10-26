plugins {
    alias(libs.plugins.kotlin.jvm)
}

/**
 * ACTIVITY Фаза 1: аннотация для каталога квестовых примитивов.
 *
 * Модуль намеренно **без KSP**: аннотацию видят авторы примитивов
 * (например, `activity-model`), а процессор живёт отдельно
 * (`:primitive-catalog-ksp`). Иначе KSP-плагин пришлось бы подключать
 * в каждый модуль, где есть примитивы — а он тянет symbol-processing
 * в classpath и замедляет сборку.
 */
dependencies {
    testImplementation(libs.kotlin.test)
}
