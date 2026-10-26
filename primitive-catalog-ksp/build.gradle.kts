plugins {
    alias(libs.plugins.kotlin.jvm)
}

/**
 * ACTIVITY Фаза 1: KSP-процессор, собирающий `@PrimitiveDoc` в каталог.
 *
 * Не зависит от `:primitive-catalog`: аннотация читается по FQN из
 * метаданных, а сгенерированный код обращается к `PrimitiveEntry`
 * **в модуле-потребителе** (процессор только генерирует текст).
 * Так процессор не тянет аннотацию в свой classpath и не ломается,
 * если её переименуют — просто перестанет находить (тест это поймает).
 */
dependencies {
    implementation("com.google.devtools.ksp:symbol-processing-api:${libs.versions.ksp.get()}")
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
