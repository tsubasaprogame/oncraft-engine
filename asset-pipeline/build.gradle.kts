plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.kotlin.reflect)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.jupiter.params)
}

// Regenerates the committed cross-language fixture with the Kotlin writer.
// Offline, deterministic and safe to rerun: input files live in src/test/fixtures.
tasks.register<JavaExec>("generateAssetPackFixture") {
    group = "asset"
    description = "Cook the cross-language OCPK fixture with AssetPackCookCli"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("org.oncraft.asset.pipeline.AssetPackCookCli")
    val fixtureSource = layout.projectDirectory.dir("src/test/fixtures/asset-pack")
    val fixtureOutput = rootProject.layout.projectDirectory
        .dir("render-client-rs/crates/oncraft-asset/tests/fixtures")
    args(
        "--manifest", fixtureSource.file("manifest.json").asFile.absolutePath,
        "--source", fixtureSource.dir("cooked").asFile.absolutePath,
        "--output", fixtureOutput.file("asset-pack-v1.ocpk").asFile.absolutePath,
        "--json", fixtureOutput.file("asset-pack-v1.json").asFile.absolutePath,
    )
}
