plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    api(project(":space-model"))
    api(project(":system-state"))
    api(project(":tick-model"))
}
