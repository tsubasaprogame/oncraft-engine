plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":player-model"))
    api(project(":reputation"))
    implementation(libs.kotlin.coroutines.core)
    implementation(project(":event"))
}
