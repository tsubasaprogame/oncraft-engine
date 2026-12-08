plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
    id("jacoco")
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// The process entry point is exercised by the live stand, not unit tests.
tasks.withType<org.gradle.testing.jacoco.tasks.JacocoReportBase>().configureEach {
    classDirectories.setFrom(
        sourceSets.main.get().output.asFileTree.matching {
            exclude("org/oncraft/render/bridge/BridgeMainKt\$main\$1.class")
        },
    )
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.80".toBigDecimal()
            }
        }
        rule {
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.75".toBigDecimal()
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestReport, tasks.jacocoTestCoverageVerification)
}

application {
    mainClass.set("org.oncraft.render.bridge.BridgeMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    systemProperty("oncraft.templates.dir", rootDir.resolve("content/templates").absolutePath)
    systemProperty("oncraft.systems.dir", rootDir.resolve("content/systems").absolutePath)
    systemProperty(
        "oncraft.saves.dir",
        System.getProperty("oncraft.saves.dir") ?: rootDir.resolve("saves").absolutePath,
    )
    listOf(
        "oncraft.render.port",
        "oncraft.systemId",
        "oncraft.render.shipCount",
        "oncraft.render.startNear",
        "oncraft.render.combatStand",
        "oncraft.render.timeScale",
        "oncraft.render.protocol",
        "oncraft.engine.path",
        "oncraft.saves.dir",
        "oncraft.seed",
    ).forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
}

tasks.test {
    systemProperty("oncraft.projectRoot", rootProject.projectDir.absolutePath)
}

dependencies {
    api(project(":render-api"))
    api(project(":render-protocol-v2"))
    api(project(":slices-root"))
    implementation(project(":engine-core"))
    implementation(libs.kotlin.coroutines.core)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
