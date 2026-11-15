plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
    id("jacoco")
}

val glOnlyClasses = listOf(
    "**/GlRenderer*",
    "**/InstancedMesh*",
    "**/CombatGlOverlay*",
    "**/LocationGlOverlay*",
    "**/InteractionGlOverlay*",
    "**/LwjglMain*",
    "**/SkyDomeRenderer*",
    "**/GlShaderProgram*",
    "**/StbTexture*",
    "**/TexturedModelRenderer*",
    "**/CloudNoiseVolumes*",
    "**/CloudBlitter*",
    "**/CloudGlState*",
    "**/CubeWeatherField*",
    "**/VolumetricCloudRenderer*",
    "**/EarthCapture*",
)

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    classDirectories.setFrom(files(classDirectories.map { fileTree(it) { exclude(glOnlyClasses) } }))
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    classDirectories.setFrom(files(classDirectories.map { fileTree(it) { exclude(glOnlyClasses) } }))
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
    mainClass.set("org.oncraft.render.lwjgl.LwjglMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    listOf(
        "oncraft.render.port",
        "oncraft.render.benchmark",
        "oncraft.render.scene",
        "oncraft.render.seed",
        "oncraft.render.commit",
        "oncraft.render.probe",
        "oncraft.render.stress",
        "oncraft.render.vsync",
        "oncraft.render.maxP95Ms",
        "oncraft.render.theme",
        "oncraft.render.sky",
        "oncraft.render.skyBrightness",
        "oncraft.render.skySaturation",
        "oncraft.render.starBrightness",
        "oncraft.render.starSaturation",
        "oncraft.render.starGlow",
        "oncraft.render.starParallax",
        "oncraft.render.skyMode",
        "oncraft.render.skyQuality",
        "oncraft.render.skyProfile",
        "oncraft.render.skyWatch",
        "oncraft.render.earthPreview",
        "oncraft.render.earthSun",
        "oncraft.render.earthCapture",
        "oncraft.render.cloudQuality",
    ).forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
}

dependencies {
    api(project(":render-api"))
    implementation(project(":render-snapshot-client"))
    implementation(project(":audio-openal"))
    implementation(libs.lwjgl.core)
    implementation(libs.lwjgl.opengl)
    implementation(libs.lwjgl.glfw)
    implementation(libs.lwjgl.joml)
    implementation(libs.lwjgl.stb)
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    runtimeOnly("org.lwjgl:lwjgl:${libs.versions.lwjgl.get()}:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-opengl:${libs.versions.lwjgl.get()}:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-glfw:${libs.versions.lwjgl.get()}:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-stb:${libs.versions.lwjgl.get()}:natives-windows")
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
