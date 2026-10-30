plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    api(project(":system-state"))
    api(project(":space-model"))
    api(project(":tick-model"))
    api(project(":flight-engine"))
    api(project(":combat-model"))
    // TD-63 шаг 5: бой слит в сессию — её интерфейс теперь знает о CombatState.
    api(project(":combat-model"))
    // Задача 0.2 (§5.12): `instanceRegistry` нужен UI, чтобы показать груз NPC
    // без каста к `SystemSession`.
    api(project(":world-engine"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
