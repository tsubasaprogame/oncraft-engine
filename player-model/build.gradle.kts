plugins { id("oncraft.jackson-library") }

dependencies {
    api(project(":core"))
    api(project(":inventory-model"))
    api(project(":ship-model"))
    api(project(":activity-model"))
}
