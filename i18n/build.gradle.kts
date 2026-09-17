plugins {
    kotlin("jvm") version "2.1.20"
}

group = "org.oncraft"
version = "1.0.0"

repositories {
    mavenCentral()
}

dependencies {
    api(project(":core"))
    
    implementation(kotlin("stdlib"))
    implementation(kotlin("reflect"))
    
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnitPlatform()
}
