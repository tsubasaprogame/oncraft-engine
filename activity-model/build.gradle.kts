plugins {
    id("oncraft.jackson-library")
    // ACTIVITY phase 1: primitive catalog generation.
    // KSP runs only for main; generated metadata is not needed by tests.
    alias(libs.plugins.ksp)
}

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    api(project(":stat"))
    api(project(":primitive-catalog"))
    ksp(project(":primitive-catalog-ksp"))
}

/**
 * ACTIVITY phase 1: catalog generation for `main` only.
 *
 * KSP must not run for the test source set: generated metadata is a main
 * classpath concern, and the test classpath already sees the main output.
 */
ksp {
    arg("oncraft.primitiveCatalog.skip", "true")
}

tasks.matching { it.name == "kspTestKotlin" }.configureEach {
    enabled = false
}
