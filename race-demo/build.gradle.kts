plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    mainClass.set("org.oncraft.race.demo.RaceDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    listOf(
        "oncraft.render.port",
        "oncraft.race.preset",
        "oncraft.race.skinned",
        "oncraft.race.bots",
        "oncraft.race.model.body",
        "oncraft.race.model.wheel",
        "oncraft.race.model.wheelFront",
        "oncraft.race.model.wheelRear",
        "oncraft.race.model.wheelFrontRight",
        "oncraft.race.model.wheelRearRight",
        "oncraft.race.model.manifest",
        "oncraft.race.model.car",
        "oncraft.race.model.livery",
        "oncraft.race.model.health",
        "oncraft.race.world.model",
        "oncraft.race.world.manifest",
        "oncraft.race.world.position",
        "oncraft.race.world.yaw",
        "oncraft.race.world.scale",
        "oncraft.race.track",
    ).forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
    // Optional truck/world model paths and manifests: the launcher supplies
    // ORG_GRADLE_PROJECT_raceModel*/raceWorld* environment variables so local
    // paths with spaces survive the cmd argument chain.
    mapOf(
        "raceModelBody" to "oncraft.race.model.body",
        "raceModelWheel" to "oncraft.race.model.wheel",
        "raceModelWheelFront" to "oncraft.race.model.wheelFront",
        "raceModelWheelRear" to "oncraft.race.model.wheelRear",
        "raceModelWheelFrontRight" to "oncraft.race.model.wheelFrontRight",
        "raceModelWheelRearRight" to "oncraft.race.model.wheelRearRight",
        "raceModelManifest" to "oncraft.race.model.manifest",
        "raceModelCar" to "oncraft.race.model.car",
        "raceModelLivery" to "oncraft.race.model.livery",
        "raceModelHealth" to "oncraft.race.model.health",
        "raceWorldModel" to "oncraft.race.world.model",
        "raceWorldManifest" to "oncraft.race.world.manifest",
        "raceWorldPosition" to "oncraft.race.world.position",
        "raceWorldYaw" to "oncraft.race.world.yaw",
        "raceWorldScale" to "oncraft.race.world.scale",
        "raceTrack" to "oncraft.race.track",
    ).forEach { (gradleProperty, systemPropertyName) ->
        providers.gradleProperty(gradleProperty).orNull?.let { value ->
            systemProperty(systemPropertyName, value)
        }
    }
}

dependencies {
    // RenderTcpServer is the existing single-client loopback transport.
    implementation(project(":render-bridge"))
    implementation(project(":physics-jolt"))
    // Pure tick-driven race rules and the deterministic waypoint driver.
    implementation(project(":race-rules"))
    // Deterministic CPU sampling for the opt-in skinned bar.
    implementation(project(":animation-core"))
    // Optional telemetry-derived vehicle presets for the demo.
    implementation(project(":forza-telemetry"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
