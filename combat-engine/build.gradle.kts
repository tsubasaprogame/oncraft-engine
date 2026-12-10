plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":combat-model"))
    api(project(":system-state"))
    api(project(":flight-engine"))
    api(project(":space-model"))
    api(project(":event"))
    api(project(":tick-model"))
}
