plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":blueprint-model"))
    api(project(":template-model"))
    api(project(":ship-model"))
    api(project(":character-model"))
    api(project(":item-model"))
    api(project(":inventory-model"))

    testImplementation(libs.jackson.databind)
    testImplementation(libs.jackson.module.kotlin)
}

tasks.test {
    // NpcLoadoutBalanceTest reads real fixtures from content/.
    systemProperty("oncraft.projectRoot", rootProject.projectDir.absolutePath)
}
