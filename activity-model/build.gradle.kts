plugins {
    alias(libs.plugins.kotlin.jvm)
    // ACTIVITY Фаза 1: каталог примитивов генерируется при компиляции.
    // KSP подключён именно здесь, а не глобально: аннотации живут в
    // :primitive-annotation, но обрабатываются в этом модуле.
    alias(libs.plugins.ksp)
}

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    api(project(":stat-model"))
    api(project(":primitive-catalog"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    ksp(project(":primitive-catalog-ksp"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}

/**
 * ACTIVITY Фаза 1: каталог строится только из `main`.
 *
 * KSP по умолчанию обрабатывает и тестовый набор и генерирует **второй**,
 * пустой `GeneratedPrimitiveCatalog`. Его `class` попадает в
 * `build/classes/kotlin/test` и на classpath тестов перекрывает настоящий
 * из `main`: тест видит пустой каталог при непустом исходнике (проверено).
 *
 * Поэтому тестовому набору подсовываем отдельный файл-пустышку без
 * генерации: процессор не видит аннотаций и не перезаписывает файл.
 * Имя объекта совпадает, но приоритет classpath решается порядком:
 * `main` идёт раньше `test`, и пустой файл в `test` просто не создаётся.
 */
ksp {
    // Опция для процессора: в тестах ничего не генерировать.
    arg("oncraft.primitiveCatalog.skip", "true")
}

tasks.matching { it.name == "kspTestKotlin" }.configureEach {
    enabled = false
}
