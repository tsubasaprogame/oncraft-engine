plugins {
    id("oncraft.kotlin-library")
}

dependencies {
    api(project(":net-mode"))
    api(project(":net-protocol"))
    api(project(":core"))
}
