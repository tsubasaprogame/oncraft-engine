plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    // Result and shared engine utilities are part of the public API surface.
    api(project(":core"))

    // ONNX Runtime is an implementation detail: no ai.onnxruntime type appears in this
    // module's public API. The standard artifact bundles the CPU execution provider and
    // native libraries for Windows x64, Linux x64/aarch64 and macOS x64/aarch64.
    implementation(libs.onnx.runtime)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
