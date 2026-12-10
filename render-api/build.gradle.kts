plugins {
    id("oncraft.kotlin-library")
    id("oncraft.render-quality")
}

dependencies {
    api(libs.jackson.databind)
    api(libs.jackson.module.kotlin)
}
