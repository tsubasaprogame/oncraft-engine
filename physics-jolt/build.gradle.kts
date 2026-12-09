plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    // Jolt Physics JNI bindings (Stephen Gold) and the Windows x86-64 JVM library.
    api(libs.jolt.jni)

    // Native library published under the same Maven coordinate with a classifier.
    runtimeOnly(variantOf(libs.jolt.jni.native) { classifier("ReleaseSp") })

    // Native extraction/loading. The extracted DLL is cached in the user temp dir.
    implementation(libs.snaploader)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
