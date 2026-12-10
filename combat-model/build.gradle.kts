plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    api(project(":system-state"))
    api(project(":space-model"))
    api(project(":tick-model"))
    api(project(":world"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(project(":ship-model"))
    testImplementation(project(":faction-model"))
}
