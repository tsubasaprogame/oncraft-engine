plugins {
    alias(libs.plugins.kotlin.jvm) apply false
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
