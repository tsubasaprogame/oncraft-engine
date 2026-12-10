plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":activity-model"))
    api(project(":player-model"))
    api(project(":event"))
    api(project(":stat"))

    testImplementation(libs.jackson.databind)
    testImplementation(libs.jackson.module.kotlin)
}
