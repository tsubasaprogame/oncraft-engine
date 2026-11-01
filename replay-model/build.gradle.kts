plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    // Только модель: ни :slices-*, ни UI. Лог команд должен читаться
    // и писаться кем угодно, включая будущий сетевой слой.
    api(project(":core"))
    // Снапшот сессии работает с игровыми моделями: без них capture/restore
    // пришлось бы делать в :slices-session, где ему не место.
    api(project(":system-state"))
    api(project(":player-model"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.slf4j.api)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
