plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":system-state"))
    api(project(":space-model"))
    api(project(":galaxy"))
    api(project(":faction-model"))
    // NpcEconomy references market contracts; world keeps the model boundary.
    api(project(":market-model"))

    implementation(libs.jackson.module.kotlin)
}
