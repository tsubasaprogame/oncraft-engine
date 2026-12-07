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

// Coverage report stays available, but the public engine does not gate the
// build on a percentage: game-content integration tests are not included here.
tasks.check {
    dependsOn(tasks.jacocoTestReport)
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
    api(project(":slices-root"))
    implementation(libs.kotlin.coroutines.core)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
