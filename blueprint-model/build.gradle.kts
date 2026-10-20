plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    // INVENTORY-ROADMAP шаг 1: ModuleBlueprint.modifiers несёт StatModifier/StatOp.
    // :stat-model зависит только от Jackson — цикла нет.
    api(project(":stat-model"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
