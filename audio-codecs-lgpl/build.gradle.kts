plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Optional, NON-DEFAULT audio codec module.
//
// JLayer and jFLAC are LGPL-2.1. They must never be added to a default or
// public export of OnCraft; see docs/AUDIO-CODECS.md and docs/LICENSING.md.
// The module is excluded from the root checkLicense scan on purpose; the
// default permissive runtime is verified by :audio-openal:verifyPermissiveRuntimeClasspath.
dependencies {
    api(project(":audio-engine"))
    implementation(libs.jlayer)
    implementation(libs.jflac.codec)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    // Integration proof that ServiceLoader wiring through the real factory sees
    // these providers. Test scope only; it does not make :audio-openal depend
    // on LGPL code.
    testImplementation(project(":audio-openal"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
