plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":entity-model"))

    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
}
