plugins {
    alias(libs.plugins.kotlin.jvm)
    application
    jacoco
}

application {
    mainClass.set("org.oncraft.demo.bot.DemoBotMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    listOf("oncraft.render.port", "oncraft.demo.runDir").forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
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
        rule { limit { counter = "LINE"; value = "COVEREDRATIO"; minimum = "0.80".toBigDecimal() } }
        rule { limit { counter = "BRANCH"; value = "COVEREDRATIO"; minimum = "0.75".toBigDecimal() } }
    }
}

tasks.check { dependsOn(tasks.jacocoTestReport, tasks.jacocoTestCoverageVerification) }

dependencies {
    implementation(project(":render-snapshot-client"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
