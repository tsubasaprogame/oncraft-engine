plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":galaxy"))
    api(project(":blueprint-model"))
    api(project(":dialogue"))
    api(project(":faction-model"))
    // ACTIVITY phase 6: placeholder validation is shared with the text engine.
    api(project(":activity-model"))

    // ACTIVITY phase 6: one test parses real JSON fixtures.
    testImplementation(libs.jackson.module.kotlin)
}
