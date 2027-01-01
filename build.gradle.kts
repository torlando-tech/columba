// Top-level build file where you can add configuration options common to all sub-projects/modules.
buildscript {
    // Paparazzi 2.0.0-alpha06 declares com.android.tools:sdk-common:32.4.1, whose
    // aapt2-proto 9.4.1-15978811 upgrade makes AGP 9.1.0 derive the nonexistent
    // aapt2 binary coordinate "9.4.1-14792394" (404 everywhere) the moment a
    // resource task runs fresh. Pin AGP's own tooling versions so the classpath
    // stays internally consistent; sdk-common stays on AGP's tested 32.1.0.
    configurations.all {
        resolutionStrategy.force(
            "com.android.tools:sdk-common:32.1.0",
            "com.android.tools.build:aapt2-proto:9.1.0-14792394",
        )
    }
}

plugins {
    id("com.android.application") version "9.1.0" apply false
    id("com.android.library") version "9.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("com.google.dagger.hilt.android") version "2.60.1" apply false
    id("com.google.devtools.ksp") version "2.3.12" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
    id("io.sentry.android.gradle") version "6.1.0" apply false
    // Chaquopy — applied ONLY by :rns-backend-py (module-level, never at :app level)
    // so the kotlinBackend flavor's classpath is never polluted with the Python
    // runtime. Version matches release/v0.10.x's proven config.
    id("com.chaquo.python") version "17.0.0" apply false
    id("app.cash.paparazzi") version "2.0.0-alpha06" apply false
    id("jacoco")
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
    id("io.gitlab.arturbosch.detekt") version "1.23.8"
    id("de.aaschmid.cpd") version "3.5"
}

// Dependency locking: pin every configuration's resolved versions to a
// per-project gradle.lockfile so a changed transitive version cannot silently
// enter a build. Lockfiles are written with `./gradlew dependencies --write-locks`
// and updated deliberately; builds fail if resolution no longer matches a lockfile.
// (Root has no dependencies of its own but is included for completeness.)
allprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}

// Reproducible archives across all subprojects (including detekt-rules):
// strip per-file timestamps and sort entries by name so ZIP/JAR/APK outputs are
// byte-identical for the same inputs.
allprojects {
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

// Robolectric fetches its instrumented Android SDK jars when a test JVM starts,
// not during dependency resolution, so neither the Gradle dependency cache nor
// the "Resolve dependencies (with retry)" CI step covers them — only the
// `~/.m2/repository/org/robolectric` cache does. When that cache misses (9 of 54
// failed jobs in one 12 h window missed both the exact and the prefix key), every
// shard downloads the same 151 MB jar from repo1.maven.org at once and Maven
// Central answers HTTP 429. The fetcher does not retry, so the whole shard is
// reported as `<Class> > classMethod FAILED` (72 classes in one job) with zero
// tests executed. Route the resolver through Maven Central's Google Cloud Storage
// mirror, which serves the identical artifacts without that per-IP limit.
// `-ProbolectricRepoUrl` overrides it (an internal mirror, or repo1 to revert).
val robolectricRepoUrl =
    findProperty("robolectricRepoUrl")?.toString()
        ?: "https://maven-central.storage-download.googleapis.com/maven2"

// The Hilt annotation processor reads Kotlin class metadata via
// kotlin-metadata-jvm, which it pins to its own (older) Kotlin. The compiler
// above (org.jetbrains.kotlin.plugin.*) writes metadata 2.5.0, which Hilt
// 2.60.1/2.61 reject with "[Hilt] Provided Metadata instance has version
// 2.5.0, while maximum supported version is 2.4.0". Since dagger-2.57 the
// library is unshaded, so forcing the compiler-matching version on every
// configuration (including the processor classpaths) resolves it until
// Dagger ships the bump itself: https://github.com/google/dagger/issues/5415
allprojects {
    configurations.configureEach {
        resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
    }
}

subprojects {
    tasks.withType<Test>().configureEach {
        systemProperty("robolectric.dependency.repo.url", robolectricRepoUrl)
        // :app needs the same value on the environment channel: AGP's Robolectric
        // fork drops Test.systemProperty there (see app/build.gradle.kts's
        // JAVA_TOOL_OPTIONS block, which exists for the same reason). doFirst so
        // this appends to whatever a module configured instead of racing it.
        val repoUrlArg = "-Drobolectric.dependency.repo.url=$robolectricRepoUrl"
        doFirst {
            val existing = environment["JAVA_TOOL_OPTIONS"]?.toString().orEmpty()
            if (!existing.contains(repoUrlArg)) {
                environment("JAVA_TOOL_OPTIONS", "$existing $repoUrlArg".trim())
            }
        }
    }
}

// Apply JaCoCo, ktlint, and detekt to all subprojects (except detekt-rules)
subprojects {
    // Skip detekt-rules module - it's a pure JVM module for detekt custom rules
    if (name == "detekt-rules") return@subprojects

    apply(plugin = "jacoco")
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    configure<JacocoPluginExtension> {
        toolVersion = "0.8.14"
    }

    configure<org.jlleitschuh.gradle.ktlint.KtlintExtension> {
        // 1.5.x relaxes `discouraged-comment-location` so end-of-line trailing comments
        // on value arguments no longer trip the rule (see issue #923). 1.0.1 flagged ~550
        // such lines; they were only ever hidden by android.set(true) below, so external
        // linters (Codacy) still surfaced them. Bumping the engine fixes both.
        version.set("1.5.0")
        android.set(true)
        outputColorName.set("RED")
        // Currently advisory - there are pre-existing style violations (primarily Compose
        // function naming conventions which conflict with ktlint defaults).
        // Run `./gradlew ktlintCheck` to see violations; contributions to fix them are welcome.
        ignoreFailures.set(true)
        filter {
            exclude("**/generated/**")
            exclude("**/build/**")
        }
    }

    configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        allRules = false
        config.setFrom(files("${rootProject.projectDir}/detekt-config.yml"))
        // Baseline captures pre-existing issues. New code must pass all checks.
        // Run `./gradlew detektBaseline` to update after intentional changes.
        baseline = file("$projectDir/detekt-baseline.xml")
    }

    // detekt 1.23.x defaults its `jvmTarget` to the JVM running Gradle, and its
    // bundled Kotlin compiler refuses anything above 22, so every detekt task on
    // CI's JDK 25 died with "--jvm-target must be one of [... 22]". Pin it to the
    // bytecode the modules actually target (17) — analysis no longer depends on
    // which JDK runs the build.
    tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
        jvmTarget = "17"
    }

    // Add custom Columba detekt rules
    dependencies {
        "detektPlugins"(project(":detekt-rules"))
    }

    // Pin the javac runner to JDK 21 for every module. The pythonBackend flavor's
    // Hilt-generated *Java* (e.g. HostBackendModule_ProvidePythonCallManagerFactory)
    // makes javac read LXST-kt's Java 21 bytecode; a JDK <21 javac can't load it
    // ("bad class file"). Only the compiler JDK is pinned — source/target
    // compatibility (17) and the Kotlin toolchain are left untouched, so output
    // bytecode is unchanged. Foojay (settings.gradle.kts) downloads JDK 21 if it
    // isn't installed. CI uses JDK 25, which also satisfies this.
    // Look up the toolchain service lazily inside configureEach: a JavaCompile
    // task only exists once a java/android plugin is applied, which also registers
    // JavaToolchainService — fetching it eagerly here (before the module's plugins
    // apply) would fail configuration.
    tasks.withType(org.gradle.api.tasks.compile.JavaCompile::class.java).configureEach {
        javaCompiler.set(
            project.extensions
                .getByType(org.gradle.jvm.toolchain.JavaToolchainService::class.java)
                .compilerFor {
                    languageVersion.set(
                        org.gradle.jvm.toolchain.JavaLanguageVersion
                            .of(21),
                    )
                },
        )
    }
}

// CPD (Copy-Paste Detector) for duplicate code detection
cpd {
    language = "kotlin"
    minimumTokenCount = 100 // ~10-15 lines minimum for duplicate detection
    toolVersion = "7.7.0" // PMD version with Kotlin support
}

tasks.named<de.aaschmid.gradle.plugins.cpd.Cpd>("cpdCheck") {
    // Configure source files for all modules
    source =
        files(
            "app/src/main/java",
            "ui/src/main/java",
            "data/src/main/java",
            "domain/src/main/kotlin",
            "reticulum/src/main/java",
        ).asFileTree.matching {
            include("**/*.kt")
            exclude("**/generated/**")
            exclude("**/build/**")
        }
    // Advisory mode initially - duplicates are reported but don't fail the build
    ignoreFailures = true
    // Enable text report for easier reading
    reports {
        text.required.set(true)
    }
}

// Backlog ratchets. `cpdCheck` stays advisory so its report is always produced;
// these scripts fail the build when a count grows past the frozen main baseline.
// They are finalized onto `cpdCheck` because CI's existing lint step already runs
// it (and the CPD report must exist first), so no separate workflow step can drift.
fun budgetGate(
    name: String,
    script: String,
) = tasks.register<Exec>(name) {
    group = "verification"
    description = "Fails when the backlog tracked by $script grows past its frozen budget."
    workingDir = rootDir
    commandLine("python3", script)
}

val cpdBudget = budgetGate("cpdBudget", "scripts/ci/check_cpd_budget.py")
val cancellationBudget = budgetGate("cancellationBudget", "scripts/ci/check_cancellation_budget.py")
val budgetTests =
    tasks.register<Exec>("budgetTests") {
        group = "verification"
        description = "Unit-tests the backlog ratchet scripts."
        workingDir = rootDir
        commandLine("python3", "-m", "unittest", "discover", "-s", "scripts/ci", "-p", "test_*.py")
    }
tasks.named<de.aaschmid.gradle.plugins.cpd.Cpd>("cpdCheck") {
    finalizedBy(cpdBudget, cancellationBudget, budgetTests)
}

// Report-only Room query regression review. Defaults to HEAD..HEAD for a clean
// local smoke run; override the revisions with -PqueryReviewBase/-PqueryReviewHead.
val queryReviewBase = (findProperty("queryReviewBase") as String?) ?: "HEAD"
val queryReviewHead = (findProperty("queryReviewHead") as String?) ?: "HEAD"
tasks.register<Exec>("queryReview") {
    group = "verification"
    description = "Report-only Room query regression review between two git revisions."
    workingDir = rootDir
    commandLine("python3", "scripts/diagnostics/room_query_review.py", queryReviewBase, queryReviewHead)
}

// Module import-boundary architecture tests (:domain, pure JVM, source-tree
// scanner — see domain/src/test/.../arch/ModuleBoundaryArchTest.kt). They ride
// the lint job's existing `cpdCheck` invocation via finalizedBy, same pattern
// as the budget ratchets above, so no separate workflow step can drift.
tasks.named("cpdCheck") {
    finalizedBy(":domain:test", ":detekt-rules:hexConversionCheck", ":detekt-rules:bridgeHexCheck")
}

// Android Lint — progressive enforcement, NO baseline by design.
//
// Round 1 enforces `NewApi` — the check that catches API-level/minSdk mismatches
// like the readParcelable(ClassLoader, Class) crash (API 33 method on minSdk 24).
// Round 2 adds the composition/flow and intent-launch flags listed below. Each
// round widens `checkOnly` by one or a few checks, fixing that set inline BEFORE
// enforcing it. Because un-enforced checks aren't run, the backlog is faced
// check-by-check and there is never anything to baseline (a baseline would just
// permanently hide the very issues we're trying to surface).
subprojects {
    if (name == "detekt-rules") return@subprojects

    // Checks every Android module resolves.
    val baseLint: com.android.build.api.dsl.Lint.() -> Unit = {
        checkOnly += "NewApi"
        // Round 2, part 1: intent/PendingIntent flags.
        checkOnly += listOf("MutableImplicitPendingIntent", "UnsafeIntentLaunch")
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = false // enforced via the dedicated `lint` task in CI, not release assembly
    }

    // Compose checks only exist where the Compose lint registry is on the lint
    // classpath; an unknown id fails the build (UnknownIssueId). These are the
    // modules with `buildFeatures.compose = true` — add new Compose modules here.
    // `UnspecifiedRegisterReceiverFlag` is deliberately NOT enabled: it only hits
    // the deliberate USB-permission receiver (custom action) and mock receivers
    // in tests today.
    val composeModules = setOf("app", "rns-stats", "screenshot-tests", "ui")
    val composeLint: com.android.build.api.dsl.Lint.() -> Unit = {
        checkOnly +=
            listOf(
                "CoroutineCreationDuringComposition",
                "StateFlowValueCalledInComposition",
                "UnrememberedAnimatable",
                "AutoboxingStateCreation",
            )
    }

    plugins.withType<com.android.build.gradle.AppPlugin> {
        extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
            lint(baseLint)
            if (this@subprojects.name in composeModules) lint(composeLint)
        }
    }
    plugins.withType<com.android.build.gradle.LibraryPlugin> {
        extensions.configure<com.android.build.api.dsl.LibraryExtension> {
            lint(baseLint)
            if (this@subprojects.name in composeModules) lint(composeLint)
        }
    }
}

tasks.register("clean", Delete::class) {
    delete(layout.buildDirectory)
}

// Convenience task: `./gradlew installDebug` installs the app (noSentry debug variant)
tasks.register("installDebug") {
    dependsOn(":app:installNoSentryDebug")
    description = "Installs the app noSentry debug APK"
    group = "Install"
}

// Create unified coverage report task
tasks.register("jacocoTestReport", JacocoReport::class) {
    group = "verification"
    description = "Generate unified Jacoco coverage report for all modules"

    // Depend on unit tests from all modules:
    // - app: noSentryDebug variant (sentry/noSentry share the same code)
    // - reticulum, data: debug variant (no product flavors)
    subprojects.forEach { subproject ->
        // Try noSentryDebugUnitTest first (for app module), fall back to debugUnitTest (for other modules)
        val testTask =
            subproject.tasks.findByName("testNoSentryDebugUnitTest")
                ?: subproject.tasks.findByName("testDebugUnitTest")
        if (testTask != null) {
            dependsOn(testTask)
        }
    }

    // Use lazy configuration - fileTree is resolved at execution time, not registration time
    val sourceDirectoriesList = mutableListOf<File>()
    val classDirectoriesList = mutableListOf<File>()
    val execDataPatterns = mutableListOf<String>()

    subprojects.forEach { subproject ->
        // Add source directories (these exist at registration time)
        val sourceDir = subproject.file("src/main/java")
        if (sourceDir.exists()) {
            sourceDirectoriesList.add(sourceDir)
        }
        val kotlinSourceDir = subproject.file("src/main/kotlin")
        if (kotlinSourceDir.exists()) {
            sourceDirectoriesList.add(kotlinSourceDir)
        }

        // Add patterns for class directories and exec data (resolved at execution time)
        val buildDir =
            subproject.layout.buildDirectory
                .get()
                .asFile
        // Use ASM-transformed classes which contain all classes including UI/Compose
        // Try both variant paths - noSentryDebug for app, debug for other modules
        classDirectoriesList.add(File("$buildDir/intermediates/classes/noSentryDebug/transformNoSentryDebugClassesWithAsm/dirs"))
        classDirectoriesList.add(File("$buildDir/intermediates/classes/debug/transformDebugClassesWithAsm/dirs"))
        // Android puts coverage data in outputs/unit_test_code_coverage/
        execDataPatterns.add("$buildDir/outputs/unit_test_code_coverage/noSentryDebugUnitTest")
        execDataPatterns.add("$buildDir/outputs/unit_test_code_coverage/debugUnitTest")
    }

    sourceDirectories.setFrom(sourceDirectoriesList)

    // Use provider for lazy evaluation - resolved at execution time
    classDirectories.setFrom(
        provider {
            classDirectoriesList.filter { it.exists() }.map { dir ->
                fileTree(dir) {
                    exclude(
                        "**/R.class",
                        "**/R\$*.class",
                        "**/BuildConfig.*",
                        "**/Manifest*.*",
                        "**/*Test*.*",
                        "**/Hilt_*.*",
                        "**/*_Factory.*",
                        "**/*_MembersInjector.*",
                    )
                }
            }
        },
    )

    // Use provider for lazy evaluation - resolved at execution time
    executionData.setFrom(
        provider {
            execDataPatterns.mapNotNull { dirPath ->
                val execDir = File(dirPath)
                if (execDir.exists()) {
                    fileTree(execDir) { include("*.exec") }
                } else {
                    null
                }
            }
        },
    )

    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(false)
    }
}

tasks.maybeCreate("check").dependsOn(":detekt-rules:checkBackgroundArchitecture")
