import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

/**
 * Quality gate for render modules: JaCoCo XML/HTML reports plus the project-wide
 * LINE >= 80 % / BRANCH >= 75 % thresholds.
 *
 * Modules that must exclude generated or GL-only classes (render-lwjgl,
 * render-protocol-v2, render-bridge) keep their own explicit classDirectories
 * configuration and do not apply this convention yet.
 */
plugins {
    id("jacoco")
}

tasks.withType<JacocoReport>().configureEach {
    dependsOn(tasks.named("test"))
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.withType<JacocoCoverageVerification>().configureEach {
    dependsOn(tasks.named("test"))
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

tasks.named("check") {
    dependsOn("jacocoTestReport", "jacocoTestCoverageVerification")
}
