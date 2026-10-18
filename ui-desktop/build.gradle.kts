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
    implementation(project(":system-state"))
    implementation(project(":galaxy-engine"))
    implementation(project(":dialogue-model"))
    implementation(project(":dialogue-engine"))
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

// TD-142: при packaging IDE-пути (../content/...) не добавляем — иначе они
// попадут в .cfg рядом с $APPDIR-путями и каждое свойство будет объявлено дважды.
// taskNames пуст при запуске из IDE/composite — тогда isPackaging = false,
// что и нужно: IDE дистрибутив не собирает.
val isPackaging = gradle.startParameter.taskNames.any { task ->
    task.contains("createDistributable", ignoreCase = true) ||
    task.contains("packageDistributable", ignoreCase = true) ||
    task.contains("packageMsi", ignoreCase = true) ||
    task.contains("packageExe", ignoreCase = true) ||
    task.contains("runDistributable", ignoreCase = true)
}

compose.desktop {
    application {
        mainClass = "org.oncraft.ui.desktop.MainKt"

        // IDE-пути ТОЛЬКО для gradlew :ui-desktop:run (cwd = ui-desktop/).
        if (!isPackaging) {
            jvmArgs += listOf(
                "-Doncraft.templates.dir=../content/templates",
                "-Doncraft.items.dir=../content/items",
                "-Doncraft.markets.dir=../content/markets",
                "-Doncraft.galaxy.dir=../content/galaxy",
                "-Doncraft.blueprints.dir=../content/blueprints",
                "-Doncraft.dialogues.dir=../content/dialogues",
                "-Doncraft.activities.dir=../content/activities",
                "-Doncraft.systems.dir=../content/systems",
                "-Doncraft.factions.dir=../content/factions",
                "-Doncraft.saves.dir=../saves",
                "-Doncraft.assets.dir=../content/assets",
                "-Doncraft.assetDefaults.dir=../content/blueprints/defaults",
                "-Doncraft.modules.dir=../content/modules",
                "-Doncraft.hulls.dir=../content/hulls",
                "-Doncraft.aiProfiles.dir=../content/ai_profiles",
                "-Doncraft.stats.dir=../content/stats",
                "-Doncraft.social.dir=../content/social"
            )
        }

        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi
            )
            packageName = "OnCraft"
            packageVersion = "14.0.0"
            description = "OnCraft - Space RPG"

            // TD-142: для упакованного .exe.
            // $APPDIR = каталог с .cfg (OnCraft/app), поэтому $APPDIR/../ = OnCraft/,
            // то есть $APPDIR/../content = OnCraft/content.
            // $APPDIR разворачивается JPackage в абсолютный путь → не зависит от cwd.
            // В Kotlin-строке экранируется как \$APPDIR, иначе Kotlin подставит
            // пустую переменную при сборке. В .cfg попадает буквальный $APPDIR.
            jvmArgs += listOf(
                "-Doncraft.templates.dir=\$APPDIR/../content/templates",
                "-Doncraft.items.dir=\$APPDIR/../content/items",
                "-Doncraft.markets.dir=\$APPDIR/../content/markets",
                "-Doncraft.galaxy.dir=\$APPDIR/../content/galaxy",
                "-Doncraft.blueprints.dir=\$APPDIR/../content/blueprints",
                "-Doncraft.dialogues.dir=\$APPDIR/../content/dialogues",
                "-Doncraft.activities.dir=\$APPDIR/../content/activities",
                "-Doncraft.systems.dir=\$APPDIR/../content/systems",
                "-Doncraft.factions.dir=\$APPDIR/../content/factions",
                "-Doncraft.saves.dir=\$APPDIR/../saves",
                "-Doncraft.assets.dir=\$APPDIR/../content/assets",
                "-Doncraft.assetDefaults.dir=\$APPDIR/../content/blueprints/defaults",
                "-Doncraft.modules.dir=\$APPDIR/../content/modules",
                "-Doncraft.hulls.dir=\$APPDIR/../content/hulls",
                "-Doncraft.aiProfiles.dir=\$APPDIR/../content/ai_profiles",
                "-Doncraft.stats.dir=\$APPDIR/../content/stats",
                "-Doncraft.social.dir=\$APPDIR/../content/social"
            )
        }
    }
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}