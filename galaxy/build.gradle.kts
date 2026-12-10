plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":space-model"))

    // Model serialization and route validation.
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.kotlin.reflect)

    // Engine: route/jump execution and fuel pricing.
    implementation(libs.kotlin.coroutines.core)
    implementation(project(":event"))

    testImplementation(libs.junit.jupiter.params)
}
