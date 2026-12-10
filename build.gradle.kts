import com.github.jk1.license.filter.SpdxLicenseBundleNormalizer
import com.github.jk1.license.render.InventoryHtmlReportRenderer
import com.github.jk1.license.render.ReportRenderer

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    // Generates a per-project license inventory and verifies it against
    // config/allowed-licenses.json. Apache-2.0, so it is safe for CI. The
    // report resolves runtimeClasspath only; test-only dependencies (JUnit,
    // which is EPL-2.0) are not shipped and are excluded by design.
    alias(libs.plugins.license.report)
}

allprojects {
    group = "org.oncraft"
    version = "0.1.0-SNAPSHOT"
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
            }
        }
        mavenCentral()
    }
}

licenseReport {
    // Scan the root project and every module from the root task, so
    // `./gradlew checkLicense` is a single CI gate.
    projects = arrayOf(project) + project.subprojects
    configurations = arrayOf("runtimeClasspath")
    renderers = arrayOf<ReportRenderer>(
        InventoryHtmlReportRenderer("index.html", "OnCraft runtime dependencies"),
    )
    // Normalize POM license names to SPDX identifiers so the allow-list below
    // does not depend on vendor spelling.
    filters = arrayOf(SpdxLicenseBundleNormalizer())
    allowedLicensesFile = layout.projectDirectory.file("config/allowed-licenses.json")
}

subprojects {
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(17)
        }
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            testLogging { events("passed", "skipped", "failed") }

            // Потолок памяти на тестовую JVM.
            //
            // Без него каждый тестовый воркер брал дефолтные 1/4 ОЗУ, а на
            // 60 модулях это давало своп и зависание машины на полном прогоне.
            // Compose-тесты в :ui-desktop тяжёлые, им нужно больше —
            // модуль переопределяет это значение у себя.
            maxHeapSize = "512m"

            // Один форк на модуль, последовательно внутри него:
            // параллельные тестовые JVM давали пик по памяти без выигрыша
            // по времени (тесты короткие, а старт JVM дорогой).
            maxParallelForks = 1

            // Упавший тест не должен тянуть за собой весь модуль:
            // после 20 падений прогон бессмысленен для диагностики.
            failFast = false
        }
    }
}
