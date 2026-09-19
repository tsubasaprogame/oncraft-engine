plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose)
    alias(libs.plugins.kotlin.compose)
}

dependencies {
    implementation(project(":core"))
    implementation(project(":app"))
    implementation(project(":galaxy-model"))
    implementation(project(":grid-model"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
}

compose.desktop {
    application {
        mainClass = "org.oncraft.ui.desktop.MainKt"
    }
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
