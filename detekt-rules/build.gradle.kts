plugins {
    kotlin("jvm")
}

dependencies {
    compileOnly("io.gitlab.arturbosch.detekt:detekt-api:1.23.8")
    // kotlin-compiler-embeddable needs coroutines at runtime; the uiTextDump
    // JavaExec classpath is compileClasspath, so it must be declared here.
    compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")

    testImplementation("io.gitlab.arturbosch.detekt:detekt-core:1.23.8")
    testImplementation("io.gitlab.arturbosch.detekt:detekt-test:1.23.8")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    // Gradle 9 requires the launcher to be on the test runtime classpath explicitly
    // since `useJUnitPlatform()` no longer ships it transitively.
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
    systemProperty("architecture.testClasspath", sourceSets.test.get().runtimeClasspath.asPath)
    systemProperty("repository.root", rootProject.projectDir.absolutePath)
}

// Sink-equivalence dumper (i18n ticket 23). Usage:
//   ./gradlew :detekt-rules:uiTextDump -PdumpRoot=<repoRoot> -PdumpOut=<file> [-PdumpFiles=a.kt,b.kt]
tasks.register<JavaExec>("hexConversionCheck") {
    group = "verification"
    description = "Full-source production Kotlin scan for per-byte hex formatting and chunk-list hex decoding"
    mainClass.set("network.columba.app.detekt.architecture.HexConversionMainKt")
    classpath = files(sourceSets.main.get().output, configurations.compileClasspath.get())
    workingDir = rootDir
    argumentProviders +=
        CommandLineArgumentProvider {
            var root = "."
            if (project.hasProperty("hexScanRoot")) {
                root = project.findProperty("hexScanRoot") as String
            }
            buildList {
                add("--root"); add(root)
            }
        }
}

val bridgeManifestFile = layout.buildDirectory.file("bridge-contract.tsv").get().asFile

tasks.register<JavaExec>("bridgeContractDump") {
    group = "verification"
    description = "Full-source Kotlin PSI inventory for the private Python/JVM callback bridge"
    mainClass.set("network.columba.app.detekt.architecture.BridgeContractMainKt")
    classpath = files(sourceSets.main.get().output, configurations.compileClasspath.get())
    workingDir = rootDir
    argumentProviders +=
        CommandLineArgumentProvider {
            buildList {
                add("--root"); add(".")
                add("--out"); add(bridgeManifestFile.absolutePath)
            }
        }
}

tasks.register<Exec>("bridgeHexCheck") {
    group = "verification"
    description = "Fails on hex encode→decode pairs in private Python/JVM callback payload contracts"
    dependsOn("bridgeContractDump")
    workingDir = rootDir
    commandLine(
        "python3",
        "scripts/ci/check_bridge_hex_pairs.py",
        "--root",
        ".",
        "--manifest",
        bridgeManifestFile.relativeTo(rootDir).path,
    )
}

tasks.register<JavaExec>("uiTextDump") {
    group = "verification"
    description = "Dump ordered UI-text skeletons for the sink-equivalence gate"
    mainClass.set("network.columba.app.detekt.dump.MainKt")
    classpath = files(sourceSets.main.get().output, configurations.compileClasspath.get())
    workingDir = rootDir
    argumentProviders +=
        CommandLineArgumentProvider {
            val root = (project.findProperty("dumpRoot") as String?) ?: "."
            val out = (project.findProperty("dumpOut") as String?) ?: error("usage: -PdumpOut=<file>")
            val files = (project.findProperty("dumpFiles") as String?)
            buildList {
                add("--root"); add(root)
                add("--out"); add(out)
                if (!files.isNullOrBlank()) { add("--files"); add(files) }
            }
        }
}

// The mandatory gate consumes raw PSI before Detekt applies @Suppress or a module baseline.
// Use the project graph, not a changed-file list. The inventory task is a separate entry point.
val applicationModules = rootProject.subprojects
    .filterNot { it == project || it.name == "screenshot-tests" }
    .map { it.projectDir.relativeTo(rootDir).invariantSeparatorsPath }
    .sorted()

fun backgroundCheck(name: String, entry: String) = tasks.register<JavaExec>(name) {
    group = "verification"
    mainClass.set("network.columba.app.detekt.architecture.$entry")
    classpath = files(sourceSets.main.get().output, configurations.compileClasspath.get())
    workingDir = rootDir
    maxHeapSize = "1536m"
    systemProperty("architecture.modules", applicationModules.joinToString(","))
    // Always inspect the current checkout, including new and untracked production sources.
    outputs.upToDateWhen { false }
}

val checkBackgroundArchitecture = backgroundCheck("checkBackgroundArchitecture", "CheckArchitecture")
backgroundCheck("inventoryBackgroundArchitecture", "InventoryArchitecture")
tasks.named("check") { dependsOn(checkBackgroundArchitecture) }
