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

/**
 * Validates that all messages_*.properties in :i18n
 * are written in UTF-8 without BOM. Fails the build if not.
 */
tasks.register("validatePropertiesEncoding") {
    val resourcesDir = layout.projectDirectory.dir("src/main/resources/i18n")
    doLast {
        val dir = resourcesDir.asFile
        if (!dir.exists()) {
            throw GradleException("i18n resources dir not found: $dir")
        }
        var failed = false
        dir.listFiles { f -> f.name.endsWith(".properties") }?.forEach { file ->
            val bytes = file.readBytes()
            // Check BOM (EF BB BF)
            if (bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()
            ) {
                logger.error("BOM detected in ${file.name}")
                failed = true
            }
            // Check: if there are bytes > 127, they must be valid UTF-8
            val nonAscii = bytes.any { it.toInt() and 0xFF > 127 }
            if (nonAscii) {
                try {
                    val text = bytes.toString(Charsets.UTF_8)
                    // If there is replacement char U+FFD — not valid UTF-8
                    if (text.contains('\uFFFD')) {
                        logger.error("File ${file.name} is NOT valid UTF-8")
                        failed = true
                    }
                } catch (e: Exception) {
                    logger.error("File ${file.name} is NOT valid UTF-8: ${e.message}")
                    failed = true
                }
            }
            // Check: file must have enough newlines (not a one-liner)
            val newlineCount = bytes.count { it == 0x0A.toByte() }
            val crCount = bytes.count { it == 0x0D.toByte() }
            val totalNewlines = newlineCount + crCount
            if (bytes.size > 1000 && totalNewlines < 50) {
                logger.error(
                    "File ${file.name}: only $totalNewlines newlines in ${bytes.size} bytes — " +
                    "looks like one-liner (Properties.load() will miss most keys)"
                )
                failed = true
            }
        }
        if (failed) {
            throw GradleException(
                "Some .properties files have invalid encoding. " +
                "Use UTF-8 without BOM. See i18n/README.md"
            )
        }
        logger.lifecycle("All .properties files are valid UTF-8 without BOM")
    }
}

// Bind to check — runs on build
tasks.named("check") {
    dependsOn("validatePropertiesEncoding")
}
