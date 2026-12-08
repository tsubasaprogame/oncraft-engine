plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose)
    alias(libs.plugins.kotlin.compose)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    // Read-only scene documents: versioned authoring format + reflection metadata.
    implementation(project(":scene-model"))
    // Read-only live source: versioned render contract (snapshot/delta).
    implementation(project(":render-api"))
    implementation(libs.kotlin.coroutines.core)

    // Headless Compose UI tests run on the JVM; JUnit4 runner is inside the
    // Compose artifact, JUnit Platform/Vintage drive it.
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine")
    testImplementation(kotlin("test"))
}

compose.desktop {
    application {
        mainClass = "org.oncraft.editor.MainKt"

        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe)
            packageName = "OnCraftEditor"
            packageVersion = "0.1.0"
            description = "OnCraft engine editor (prototype shell)"
        }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

tasks.withType<Test>().configureEach {
    // Compose/Skia keeps native buffers; the root default of 512m is too tight.
    maxHeapSize = "1g"
}
