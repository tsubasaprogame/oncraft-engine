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
    implementation(project(":audio-openal"))
    implementation(project(":session-api"))
    implementation(project(":slices-root"))
    implementation(project(":save-model"))
implementation(project(":world-engine"))
// ACTIVITY Фаза 5: экран мини-игры. Движок квестов от игр не зависит
// (`LayerRulesTest`), но UI — это слой, которому видно всё.
implementation(project(":minigame-model"))
    implementation(libs.jackson.module.kotlin)
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    // TD-211: UI-тесты. Compose Desktop требует свой тестовый артефакт —
    // JUnit4-раннер внутри, но запускать можно через JUnit Platform.
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine")
    testImplementation(kotlin("test"))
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

        // TD-162: Compose Desktop при :ui-desktop:run берёт nativeDistributions.jvmArgs,
        // если они заданы, и игнорирует application.jvmArgs. Держать их раздельно нельзя:
        // IDE-запуск получал $APPDIR-строки без развёртывания (Loaded 0 markets,
        // [AssetLoader] not found: ...\ui-desktop\$APPDIR\..\content\assets\...).
        // Решение: ОДИН список в application.jvmArgs с условными значениями.
        val contentBase = if (isPackaging) "\$APPDIR/../content" else "../content"
        val savesBase = if (isPackaging) "\$APPDIR/../saves" else "../saves"

        jvmArgs += listOf(
            "-Doncraft.templates.dir=$contentBase/templates",
            "-Doncraft.items.dir=$contentBase/items",
            "-Doncraft.markets.dir=$contentBase/markets",
            "-Doncraft.galaxy.dir=$contentBase/galaxy",
            "-Doncraft.blueprints.dir=$contentBase/blueprints",
            "-Doncraft.dialogues.dir=$contentBase/dialogues",
            "-Doncraft.activities.dir=$contentBase/activities",
            "-Doncraft.systems.dir=$contentBase/systems",
            "-Doncraft.factions.dir=$contentBase/factions",
            "-Doncraft.saves.dir=$savesBase",
            "-Doncraft.assets.dir=$contentBase/assets",
            "-Doncraft.assetDefaults.dir=$contentBase/blueprints/defaults",
            "-Doncraft.modules.dir=$contentBase/modules",
            "-Doncraft.hulls.dir=$contentBase/hulls",
            "-Doncraft.aiProfiles.dir=$contentBase/ai_profiles",
            "-Doncraft.stats.dir=$contentBase/stats",
            "-Doncraft.social.dir=$contentBase/social"
        )

        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi
            )
            packageName = "OnCraft"
            packageVersion = "14.0.0"
            description = "OnCraft - Space RPG"
            // TD-162: jvmArgs здесь БОЛЬШЕ НЕТ.
            // Они наследуются из application.jvmArgs в .cfg;
            // при packaging contentBase = $APPDIR/../content.
        }
    }
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}

// UI-тесты читают реальные ассеты (спрайты кораблей, фоны). Без этих
// свойств AssetLoader ищет файлы в `content/assets` от CWD тестового
// раннера — а это каталог модуля, и спрайт не находится.
// TD-162 касается только :ui-desktop:run, тестам нужен свой проброс.
tasks.withType<Test>().configureEach {
    // Тестовый раннер стартует с CWD = каталог модуля (ui-desktop), а не
    // корень проекта: путь `../content` — единственный верный отсюда.
    systemProperty("oncraft.assets.dir", "../content/assets")
    systemProperty("oncraft.build.dir", layout.buildDirectory.get().asFile.absolutePath)

    // Compose-тесты тяжелее обычных: Skia держит нативные буферы, и на 512m
    // из корневого build-файла они уходили в OOM. 1 ГБ — с запасом для
    // 401 теста модуля, но всё ещё далеко от «съесть всю память».
    maxHeapSize = "1g"
}

// Sandbox для подбора параметров деформации каркаса (исследование, не игра).
// Отдельная задача, а не второй mainClass: `compose.desktop.application`
// допускает только одну точку входа, а переключать её в build-файле — значит
// ломать обычный запуск. JavaExec даёт независимую команду, которая
// использует уже собранный classpath и не требует пересборки дистрибутива.
//
// Запуск:  .\gradlew.bat :ui-desktop:runDeformationSandbox
tasks.register<JavaExec>("runDeformationSandbox") {
    group = "verification"
    description = "Deformation sandbox - подбор параметров изгиба 3D-каркаса"
    mainClass.set("org.oncraft.ui.desktop.sandbox.DeformationSandboxKt")
    classpath = sourceSets["main"].runtimeClasspath
    workingDir = projectDir
}

// Редактор 3D-каркасов: три ортопроекции, соединение точек, сохранение в JSON.
// Отдельная задача по той же причине, что и sandbox: одна точка входа в
// compose.desktop.application, а менять её ради инструмента нельзя.
//
// Запуск:  .\gradlew.bat :ui-desktop:runModelEditor
tasks.register<JavaExec>("runModelEditor") {
    group = "verification"
    description = "Model editor - рисование 3D-каркасов по трём проекциям"
    mainClass.set("org.oncraft.ui.desktop.sandbox.ModelEditorKt")
    classpath = sourceSets["main"].runtimeClasspath
    workingDir = rootDir
}

