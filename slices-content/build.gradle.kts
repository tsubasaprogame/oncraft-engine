plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":slices-core"))
    api(project(":template-model"))
    api(project(":faction-model"))
    api(project(":blueprint-model"))
    api(project(":blueprint-engine"))
    api(project(":world-engine"))
    api(project(":dialogue-model"))
    api(project(":combat-model"))
    api(project(":galaxy-model"))
    api(project(":player-model"))
    api(project(":activity-model"))
    api(project(":market-model"))
    api(project(":stat-model"))
    api(project(":social-model"))
    api(project(":space-model"))
    api(project(":formula"))
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.slf4j.api)
    implementation(libs.slf4j.simple)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}

tasks.test {
    // FileGalaxySourceJumpZoneResolutionTest читает НАСТОЯЩИЙ content/systems.
    // Рабочий каталог теста — модуль, поэтому передаём корень проекта явно.
    systemProperty("oncraft.projectRoot", rootProject.projectDir.absolutePath)
}
