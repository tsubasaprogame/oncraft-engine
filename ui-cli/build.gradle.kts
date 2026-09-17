plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(project(":core"))
    implementation(project(":i18n"))
    implementation(project(":engine"))
    implementation(project(":quest-model"))
    implementation(project(":galaxy-engine"))
    implementation(project(":player-engine"))
    implementation(project(":multiplayer-engine"))
    implementation(project(":save-model"))
    implementation(project(":template-model"))
    implementation(project(":item-model"))
    implementation(project(":inventory-model"))
    implementation(project(":event-model"))
    implementation(project(":event-engine"))
    implementation(project(":blueprint-model"))
    implementation(project(":blueprint-engine"))
    implementation(libs.jackson.module.kotlin)
    implementation(libs.kotlin.coroutines.core)
    implementation(libs.jline.terminal)
    implementation(libs.jline.reader)
    implementation(libs.jline.builtins)
    implementation(libs.slf4j.api)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
