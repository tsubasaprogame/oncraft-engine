plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose)
    alias(libs.plugins.kotlin.compose)
}

dependencies {
    implementation(project(":core"))
    implementation(project(":app"))
    implementation(project(":blueprint-engine"))
    implementation(project(":galaxy-model"))
    implementation(project(":space-model"))
    implementation(project(":player-engine"))
    implementation(project(":player-model"))
    implementation(project(":ship-model"))
    implementation(project(":ui-cli"))
    implementation(project(":system-state"))
    implementation(project(":galaxy-engine"))
    implementation(project(":dialogue-model"))
    implementation(project(":dialogue-engine"))
    implementation(project(":quest-model"))
    implementation(project(":engine"))
    implementation(project(":mission-model"))
    implementation(project(":mission-engine"))
    implementation(project(":event-model"))
    implementation(project(":i18n"))
    implementation(project(":tick-model"))
    implementation(project(":combat-engine"))
    implementation(project(":combat-model"))
    implementation(project(":audio-engine"))
    implementation(project(":session-api"))
    implementation(project(":slices-root"))
    implementation(project(":save-model"))
    implementation(project(":world-engine"))
    implementation(libs.jackson.module.kotlin)
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
}

compose.desktop {
    application {
        mainClass = "org.oncraft.ui.desktop.MainKt"

        // Для IDE (gradlew run): working dir = ui-desktop/, контент на уровень выше.
        // Для упакованного EXE: content/ лежит рядом с .exe (OnCraft/content/).
        jvmArgs += listOf(
            "-Doncraft.templates.dir=../content/templates",
            "-Doncraft.items.dir=../content/items",
            "-Doncraft.markets.dir=../content/markets",
            "-Doncraft.galaxy.dir=../content/galaxy",
            "-Doncraft.blueprints.dir=../content/blueprints",
            "-Doncraft.missions.dir=../content/missions",
            "-Doncraft.dialogues.dir=../content/dialogues",
            "-Doncraft.activities.dir=../content/activities",
            "-Doncraft.systems.dir=../content/systems",
            "-Doncraft.factions.dir=../content/factions",
            "-Doncraft.quests.dir=../quests",
            "-Doncraft.saves.dir=../saves",
            "-Doncraft.assets.dir=../content/assets",
            "-Doncraft.assetDefaults.dir=../content/blueprints/defaults",
            "-Doncraft.modules.dir=../content/modules",
            "-Doncraft.hulls.dir=../content/hulls",
            "-Doncraft.aiProfiles.dir=../content/ai_profiles",
            "-Doncraft.stats.dir=../content/stats",
            "-Doncraft.social.dir=../content/social"
        )

        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi
            )
            packageName = "OnCraft"
            packageVersion = "1.0.0"
            description = "OnCraft - Space RPG"
        }
    }
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
