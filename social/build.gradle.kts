plugins { id("oncraft.kotlin-library") }

dependencies {
    // Social actions resolve through :stat; content-agnostic.
    api(project(":stat"))
    api(project(":event"))

    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
}
