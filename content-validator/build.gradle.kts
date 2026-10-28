plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":galaxy-model"))
    api(project(":blueprint-model"))
    api(project(":dialogue-model"))
    api(project(":faction-model"))
    // ACTIVITY Фаза 6: проверка плейсхолдеров в текстах требует модели
    // активности (PlaceholderResolver живёт рядом с ней, а не в валидаторе).
    api(project(":activity-model"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    // ACTIVITY Фаза 6: тест на реальном контенте читает JSON с диска.
    testImplementation(libs.jackson.module.kotlin)
}
