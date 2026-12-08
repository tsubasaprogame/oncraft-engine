plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
api(project(":core"))
api(project(":slices-core"))
// Live frame wiring: EngineApp/Schedule compose the existing session steps.
api(project(":engine-core"))
// Контракт сетевого коопа: RemoteActionApplier принимает IncomingAction.
// Только модель, не :multiplayer-engine: правила хода остаются снаружи.
api(project(":multiplayer-model"))
    api(project(":slices-content"))
    api(project(":slices-registry"))
    api(project(":slices-domain"))
    api(project(":slices-player"))
    api(project(":world-engine"))
    api(project(":world-model"))
    api(project(":session-api"))
    api(project(":player-engine"))
    api(project(":dialogue-engine"))
api(project(":combat-engine"))
// TD-230: лог команд — инфраструктура реплея, без зависимости от UI.
api(project(":replay-model"))
    api(project(":combat-model"))
    api(project(":flight-engine"))
    api(project(":physics"))
    api(project(":ship-model"))
    api(project(":template-model"))
    api(project(":space-model"))
    api(project(":system-state"))
    api(project(":tick-model"))
    api(project(":blueprint-engine"))
    api(project(":blueprint-model"))
    api(project(":activity-model"))
    api(project(":activity-engine"))
    api(project(":market-model"))
    api(project(":market-engine"))
    api(project(":event-model"))
    api(project(":event-engine"))
    api(project(":reputation-engine"))
    api(project(":social-engine"))
    implementation(project(":stat-engine"))
    implementation(libs.kotlin.coroutines.core)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}

tasks.test {
    // HullCentreSlotTest читает реальный контент из content/hulls.
    // Рабочий каталог теста — модуль, поэтому передаём корень явно.
    systemProperty("oncraft.projectRoot", rootProject.projectDir.absolutePath)
}
