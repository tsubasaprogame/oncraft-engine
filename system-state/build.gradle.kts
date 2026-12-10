plugins { id("oncraft.jackson-library") }

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    api(project(":space-model"))
    api(project(":ship-model"))
    api(project(":item-model"))
}
