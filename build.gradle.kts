import java.net.URLClassLoader
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.zip.ZipFile

plugins {
    java
    checkstyle
    alias(libs.plugins.shadow)
    alias(libs.plugins.spotless)
    alias(libs.plugins.run.paper)
    alias(libs.plugins.paperweight.userdev)
}

group = "de.kreiscraft"
version = "0.1.0-SNAPSHOT"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.runServer {
    minecraftVersion("26.3")
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.xenondevs.xyz/releases/")
}

dependencies {
    paperweight.paperDevBundle(libs.versions.paper.get())

    implementation(libs.configurate.yaml)
    implementation(libs.snakeyaml)
    implementation(libs.jackson.databind)
    implementation(libs.slf4j.jdk14)
    implementation(libs.invui)
    implementation(libs.javalin)

    testImplementation(libs.paper.api)
    testImplementation(libs.javalin.testtools)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.junit.jupiter)
    testImplementation(libs.mockbukkit)
    testImplementation(libs.assertj.core)
    testImplementation(libs.json.schema.validator)
    // Paper bundles this driver at runtime; tests run without the paperweight classpath.
    testRuntimeOnly(libs.sqlite.jdbc)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "2g"
    // Exclude paperweight's mapped server jar from the test classpath so that
    // MockBukkit can provide its own mock server implementation without conflicts.
    classpath = classpath.filter { !it.path.contains("paperweight") }
}

// Exercise the version-specific player-data boundary with real NMS, not MockBukkit.
val nmsTest = sourceSets.create("nmsTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += output + compileClasspath
}
configurations[nmsTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[nmsTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
val testNms = tasks.register<Test>("testNms") {
    group = "verification"
    description = "Tests the offline player-data codec against the mapped Paper server."
    testClassesDirs = nmsTest.output.classesDirs
    // NMS redirects stdout/stderr through logging; use Paper's provider to avoid recursion.
    classpath = nmsTest.runtimeClasspath.filter {
        !it.name.contains("mockbukkit") && !it.name.contains("slf4j-jdk14")
    }
    workingDir = layout.buildDirectory.get().asFile
    useJUnitPlatform()
}

// Disposable real-server probe. This artifact is never included in the production plugin.
val paperTest = sourceSets.create("paperTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
}
tasks.register<Jar>("dragonFlightProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("dragon-flight-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output)
    from(sourceSets.main.get().output) {
        include("de/kreiscraft/platform/NmsDragonFlight*.class", "de/kreiscraft/platform/DragonFlightControl.class")
    }
}

tasks.register<Jar>("dragonDamageProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("dragon-damage-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { exclude("plugin.yml") }
    from(sourceSets.main.get().output) {
        include("de/kreiscraft/modules/shatteredcrown/DragonBattleAccess*.class")
        include("de/kreiscraft/platform/NmsDragonFlight*.class", "de/kreiscraft/platform/DragonFlightControl.class")
    }
    from("src/paperTest/damage-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("dragonWaveProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("dragon-wave-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/modules/shatteredcrown/DragonWaveProbe*.class") }
    from("src/paperTest/wave-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("defenderRoamingProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("defender-roaming-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/platform/DefenderRoamingProbe*.class") }
    from("src/paperTest/defender-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("finalWaveProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("final-wave-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/modules/shatteredcrown/FinalWaveProbe*.class") }
    from("src/paperTest/final-wave-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("rotationProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("rotation-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/modules/shatteredcrown/RotationProbe*.class") }
    from("src/paperTest/rotation-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("openingRosterProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("opening-roster-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/modules/shatteredcrown/OpeningRosterProbe*.class") }
    from("src/paperTest/opening-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("secondWaveProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("second-wave-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/platform/SecondWaveProbe*.class") }
    from("src/paperTest/second-wave-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("diveEncounterProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("dive-encounter-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { exclude("plugin.yml") }
    from("src/paperTest/dive-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("smashEncounterProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("smash-encounter-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/modules/shatteredcrown/SmashEncounterProbe*.class") }
    from("src/paperTest/smash-plugin.yml") { rename { "plugin.yml" } }
}

tasks.register<Jar>("releaseCandidateProbeJar") {
    dependsOn(tasks.named(paperTest.classesTaskName))
    archiveBaseName.set("release-candidate-probe")
    destinationDirectory.set(layout.buildDirectory.dir("paper-probe"))
    from(paperTest.output) { include("de/kreiscraft/modules/shatteredcrown/ReleaseCandidateProbe*.class") }
    from("src/paperTest/release-plugin.yml") { rename { "plugin.yml" } }
}

tasks.compileJava {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

tasks.shadowJar {
    archiveClassifier.set("")
    // SLF4J discovers providers through service metadata, which must be relocated too.
    mergeServiceFiles()
    filesMatching("META-INF/services/**") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
    val relocateBase = "de.kreiscraft.libs"
    relocate("io.javalin", "$relocateBase.javalin")
    relocate("org.eclipse.jetty", "$relocateBase.jetty")
    relocate("com.fasterxml.jackson", "$relocateBase.jackson")
    relocate("org.spongepowered.configurate", "$relocateBase.configurate")
    relocate("xyz.xenondevs.invui", "$relocateBase.invui")
    relocate("org.slf4j", "$relocateBase.slf4j")
}

val resourcePackZip = tasks.register<Zip>("resourcePackZip") {
    from("src/main/resourcepack")
    archiveFileName.set("resource-pack.zip")
    destinationDirectory.set(layout.buildDirectory.dir("resource-pack"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.processResources {
    from(resourcePackZip)
    filesMatching("paper-plugin.yml") {
        expand("project" to mapOf("version" to project.version.toString()))
    }
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

val verifyInvuiCompatibility = tasks.register("verifyInvuiCompatibility") {
    group = "verification"
    description = "Rejects the legacy InventoryAccess implementation that fails on modern Paper."
    dependsOn(tasks.shadowJar)

    doLast {
        val jar = tasks.shadowJar.get().archiveFile.get().asFile
        ZipFile(jar).use { zip ->
            check(zip.getEntry("xyz/xenondevs/inventoryaccess/InventoryAccess.class") == null) {
                "The shaded JAR contains legacy InventoryAccess classes that are incompatible with Paper 26.x"
            }
            val invuiClasses = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.startsWith("de/kreiscraft/libs/invui/") }
                .filter { it.name.endsWith(".class") }
                .toList()
            check(invuiClasses.isNotEmpty()) { "The shaded JAR does not contain relocated InvUI classes" }
            check(invuiClasses.none { entry ->
                zip.getInputStream(entry).readBytes().toString(Charsets.ISO_8859_1)
                    .contains("asCraftMirror")
            }) {
                "The shaded InvUI classes still contain the Paper 26.2 asCraftMirror workaround"
            }
        }
    }
}

val verifyLoggingCompatibility = tasks.register("verifyLoggingCompatibility") {
    group = "verification"
    description = "Checks that the shaded plugin discovers SLF4J and routes logs through Java logging."
    dependsOn(tasks.shadowJar)

    doLast {
        val jar = tasks.shadowJar.get().archiveFile.get().asFile
        val providerName = "de.kreiscraft.libs.slf4j.jul.JULServiceProvider"
        ZipFile(jar).use { zip ->
            val service = zip.getEntry("META-INF/services/de.kreiscraft.libs.slf4j.spi.SLF4JServiceProvider")
            check(service != null) { "The shaded JAR is missing the relocated SLF4J provider registration" }
            val providers = zip.getInputStream(service).bufferedReader().use { reader ->
                reader.readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            }
            check(providers == listOf(providerName)) {
                "The shaded JAR must register only the Java logging provider, found: $providers"
            }
        }

        // Isolate the packaged plugin from Gradle's own SLF4J implementation.
        URLClassLoader(arrayOf(jar.toURI().toURL()), ClassLoader.getPlatformClassLoader()).use { loader ->
            val factoryClass = loader.loadClass("de.kreiscraft.libs.slf4j.LoggerFactory")
            val factory = factoryClass.getMethod("getILoggerFactory").invoke(null)
            check(factory.javaClass.name == "de.kreiscraft.libs.slf4j.jul.JDK14LoggerFactory") {
                "The shaded plugin did not discover its Java logging provider: ${factory.javaClass.name}"
            }

            val loggerName = "de.kreiscraft.logging.verification"
            val julLogger = Logger.getLogger(loggerName)
            val previousParentHandlers = julLogger.useParentHandlers
            val previousLevel = julLogger.level
            val records = mutableListOf<LogRecord>()
            val handler = object : Handler() {
                override fun publish(record: LogRecord) { records.add(record) }
                override fun flush() {}
                override fun close() {}
            }
            try {
                julLogger.useParentHandlers = false
                julLogger.level = Level.ALL
                julLogger.addHandler(handler)
                val logger = factoryClass.getMethod("getLogger", String::class.java).invoke(null, loggerName)
                loader.loadClass("de.kreiscraft.libs.slf4j.Logger")
                    .getMethod("info", String::class.java).invoke(logger, "SLF4J packaging probe")
                check(records.any { it.message == "SLF4J packaging probe" && it.loggerName == loggerName }) {
                    "The shaded SLF4J logger did not deliver its message through Java logging"
                }
            } finally {
                julLogger.removeHandler(handler)
                julLogger.useParentHandlers = previousParentHandlers
                julLogger.level = previousLevel
            }
        }
    }
}

tasks.check {
    dependsOn(verifyInvuiCompatibility)
    dependsOn(verifyLoggingCompatibility)
    dependsOn(testNms)
}

spotless {
    java {
        target("src/**/*.java")
        eclipse("4.38").configFile("eclipse-formatter.xml")
        removeUnusedImports()
    }
}

checkstyle {
    toolVersion = "13.9.0"
    configFile = file("config/checkstyle/checkstyle.xml")
    isIgnoreFailures = false
}

tasks.register<Copy>("installGitHooks") {
    from(file("scripts/pre-commit"))
    into(file(".git/hooks"))
    filePermissions { unix("0755") }
}
