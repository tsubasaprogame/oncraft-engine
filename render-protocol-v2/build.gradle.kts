plugins {
    alias(libs.plugins.kotlin.jvm)
    id("jacoco")
}

// Generated protobuf Java/Kotlin is committed under render-schema/generated.
// Exclude it from coverage gates: it is reviewed by regeneration diff, not by
// line coverage.
tasks.withType<org.gradle.testing.jacoco.tasks.JacocoReportBase>().configureEach {
    classDirectories.setFrom(
        sourceSets.main.get().output.asFileTree.matching {
            exclude("org/oncraft/render/schema/v2/**")
        },
    )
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

tasks.check {
    dependsOn(tasks.jacocoTestReport, tasks.jacocoTestCoverageVerification)
}

sourceSets {
    main {
        // protoc --java_out and --kotlin_out write both extensions into one
        // tree; both compilers filter by extension.
        java.srcDir(rootDir.resolve("render-schema/generated/kotlin"))
        kotlin.srcDir(rootDir.resolve("render-schema/generated/kotlin"))
    }
}

tasks.test {
    systemProperty("oncraft.projectRoot", rootProject.projectDir.absolutePath)
    // Opt-in golden fixture regeneration; normal test runs must not write into
    // the repository.
    System.getProperty("oncraft.writeFixtures")?.let { systemProperty("oncraft.writeFixtures", it) }
    System.getProperty("oncraft.test.fixturesDir")?.let { systemProperty("oncraft.test.fixturesDir", it) }
}

dependencies {
    api(project(":render-api"))
    api(libs.protobuf.java)
    api(libs.protobuf.kotlin)
    implementation(libs.protobuf.java.util)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
