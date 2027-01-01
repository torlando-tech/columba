import java.util.Base64


plugins {
    id("com.android.application")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")

    id("io.sentry.android.gradle")
}

// Parse version from git tag (e.g., v1.2.3 -> versionName "1.2.3", versionCode calculated)
// New scheme: major * 10M + minor * 100K + patch * 1K, plus a fixed offset
// separating a patch's prerelease from its stable release:
//   v2.3.4-beta -> 20,304,000   (Play internal track)
//   v2.3.4      -> 20,304,010   (+10: keeps the ones digit free for the per-ABI
//                                APK offsets below, stays inside the patch's
//                                1000-wide block, and always outranks its beta)
// Play rejects a reused versionCode on any track, so a patch supports exactly
// one prerelease; a second one must bump the patch. Dev builds carry the stable
// offset too (+ commitCount), so an untagged build is never older than the tag
// it descends from.
//
// Release builds require exactly one vX.Y.Z[-suffix] tag at HEAD. Co-located
// tags (v2.2.5 next to v2.2.5-beta) are ambiguous: `git describe --exact-match`
// silently answers the stable tag for both, so the beta would consume the
// stable's versionCode. CI therefore passes the triggering tag via
// -PcolumbaVersionTag (or ORG_GRADLE_PROJECT_columbaVersionTag), and a local
// build that cannot tell them apart fails loudly instead of guessing.
val versionTagOverride: String? =
    providers
        .gradleProperty("columbaVersionTag")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

val versionTagPattern = Regex("""v\d+\.\d+\.\d+(-.+)?$""")
val stableVersionCodeOffset = 10

fun getVersionFromTag(): Pair<Int, String> =
    try {
        val versionString =
            (versionTagOverride ?: versionTagAtHead()).removePrefix("v")
        check(versionTagPattern.matches("v$versionString")) {
            "Unrecognized version tag: '$versionString'"
        }

        val parts = versionString.split(".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val patch =
            parts
                .getOrNull(2)
                ?.split("-")
                ?.get(0)
                ?.toIntOrNull() ?: 0
        // Prerelease tags (v2.3.4-beta, v2.3.4-rc1) keep the base code; stable
        // tags take +10 so a patch's stable always outranks its beta in Play.
        val isPrerelease = parts.getOrNull(2)?.contains('-') == true

        // New scheme: major * 10M + minor * 100K + patch * 1K (+10 for stable)
        val versionCode =
            major * 10_000_000 + minor * 100_000 + patch * 1_000 +
                if (isPrerelease) 0 else stableVersionCodeOffset
        Pair(versionCode, versionString)
    } catch (e: IllegalStateException) {
        // Ambiguous or unusable release tag: never fall through to the dev
        // branch, which would rebuild a release with a dev versionCode.
        throw e
    } catch (e: Exception) {
        // Not on exact tag - get nearest tag + commit count
        try {
            val describe =
                providers
                    .exec {
                        commandLine("git", "describe", "--tags", "--long")
                    }.standardOutput.asText
                    .get()
                    .trim()

            // Format: v0.6.4-beta-5-g1234abc or v0.6.4-5-g1234abc
            val parts = describe.removePrefix("v").split("-")
            val versionPart = parts[0] // "0.6.4"

            // Find commit count (second-to-last element before git hash)
            val commitCount = parts.getOrNull(parts.size - 2)?.toIntOrNull() ?: 0

            val versionParts = versionPart.split(".")
            val major = versionParts.getOrNull(0)?.toIntOrNull() ?: 0
            val minor = versionParts.getOrNull(1)?.toIntOrNull() ?: 0
            val patch = versionParts.getOrNull(2)?.toIntOrNull() ?: 0

            val versionCode =
                major * 10_000_000 + minor * 100_000 + patch * 1_000 +
                    stableVersionCodeOffset + commitCount
            val versionName = "$major.$minor.$patch.${commitCount.toString().padStart(4, '0')}-dev"

            println("Dev build: $versionName (versionCode=$versionCode)")
            Pair(versionCode, versionName)
        } catch (e2: Exception) {
            // No tags at all - fallback
            println("Warning: No git tags found, using fallback version")
            Pair(1_000_000, "0.0.0-dev")
        }
    }

/** The single version tag pointing at HEAD, or throw when several do. */
fun versionTagAtHead(): String {
    val versionTags =
        providers
            .exec {
                commandLine("git", "tag", "--points-at", "HEAD")
            }.standardOutput.asText
            .get()
            .lines()
            .map { it.trim() }
            .filter { versionTagPattern.matches(it) }
    check(versionTags.size <= 1) {
        "Ambiguous release tag at HEAD: ${versionTags.joinToString(", ")}. " +
            "Pass -PcolumbaVersionTag=<tag> (CI passes the triggering tag)."
    }
    return versionTags.singleOrNull() ?: throw NoSuchElementException("HEAD is not tagged")
}

fun getGitCommitHash(): String =
    try {
        providers
            .exec {
                commandLine("git", "rev-parse", "--short=7", "HEAD")
            }.standardOutput.asText
            .get()
            .trim()
    } catch (e: Exception) {
        "unknown"
    }

/**
 * Return a deterministic build timestamp (epoch millis).
 *
 * In order:
 *   1. `SOURCE_DATE_EPOCH` env var (the standard reproducible-build convention) if set.
 *   2. The HEAD commit's committer timestamp via `git log -1 --format=%ct`.
 *   3. 0L as a last-resort fallback so the build still succeeds outside a git tree.
 *
 * Using the commit timestamp (not System.currentTimeMillis()) means two builds from the
 * same commit produce the same BuildConfig.BUILD_TIMESTAMP, which keeps the APK byte-for-
 * byte reproducible.
 */
fun getReproducibleBuildTimestamp(): Long {
    System.getenv("SOURCE_DATE_EPOCH")?.toLongOrNull()?.let { return it * 1000L }
    return try {
        providers
            .exec {
                commandLine("git", "log", "-1", "--format=%ct")
            }.standardOutput.asText
            .get()
            .trim()
            .toLong() * 1000L
    } catch (_: Exception) {
        println(
            "Warning: could not read git commit timestamp; BUILD_TIMESTAMP will be 0 " +
                "(renders as 1970-01-01 on the About screen). Set SOURCE_DATE_EPOCH to override.",
        )
        0L
    }
}

val (versionCodeValue, versionNameValue) = getVersionFromTag()
val versionCodeOverride = providers.gradleProperty("columbaVersionCode").orNull?.toIntOrNull()
val versionNameOverride = providers.gradleProperty("columbaVersionName").orNull

android {
    namespace = "network.columba.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "network.columba.app"
        minSdk = 24
        targetSdk = 36
        versionCode = versionCodeOverride ?: versionCodeValue
        versionName = versionNameOverride ?: versionNameValue

        buildConfigField("String", "GIT_COMMIT_HASH", "\"${getGitCommitHash()}\"")
        buildConfigField("long", "BUILD_TIMESTAMP", "${getReproducibleBuildTimestamp()}L")
        buildConfigField("String", "COPYRIGHT_YEAR", "\"2026\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            // armeabi-v7a restored: pycodec2 removed in favor of LXST (Kotlin/C++)
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    flavorDimensions += listOf("telemetry", "rnsImpl")

    productFlavors {
        create("sentry") {
            dimension = "telemetry"
            isDefault = true
            // SENTRY_DSN from environment - Sentry enabled in release builds
            buildConfigField("String", "SENTRY_DSN", "\"${System.getenv("SENTRY_DSN") ?: ""}\"")
            // Crash reporting UI (onboarding page, settings toggle, update prompt) is
            // only present in this flavor; consent gates whether anything is uploaded.
            buildConfigField("boolean", "CRASH_REPORTING_AVAILABLE", "true")
        }
        create("noSentry") {
            dimension = "telemetry"
            // Empty DSN - Sentry fully disabled (no init, no network calls)
            buildConfigField("String", "SENTRY_DSN", "\"\"")
            // Sentry SDK is stripped from this flavor entirely (see sentryImplementation
            // + autoInstallation/ignoredFlavors below); hide all crash-reporting UI.
            buildConfigField("boolean", "CRASH_REPORTING_AVAILABLE", "false")
        }

        // RNS backend selection. `kotlinBackend` ships reticulum-kt / lxmf-kt /
        // lxst-kt natively (default). `pythonBackend` ships upstream Python
        // RNS/LXMF via Chaquopy — wired in Phase B; the flavor exists today so
        // `:rns-host`'s flavor-aware source sets resolve at configuration time.
        create("kotlinBackend") {
            dimension = "rnsImpl"
            isDefault = true
            // Distinct package + label so the EXPERIMENTAL Kotlin backend can be
            // installed side-by-side with the recommended Python backend (which
            // keeps the base `network.columba.app`). The launcher icon is also
            // badged — see src/kotlinBackend/res/.
            applicationIdSuffix = ".kt"
            versionNameSuffix = "-kt"
            // app_name lives on the flavor (not the release buildType) so each
            // backend gets its own label. The debug buildType still overrides
            // this with "columbatest" for instrumentation.
            resValue("string", "app_name", "Columba (Kotlin)")
            buildConfigField("String", "RNS_IMPL", "\"kotlin\"")
        }
        create("pythonBackend") {
            dimension = "rnsImpl"
            resValue("string", "app_name", "Columba")
            buildConfigField("String", "RNS_IMPL", "\"python\"")
        }
    }

    // No `missingDimensionStrategy("rnsImpl", ...)` here: `:app` and `:rns-host`
    // both declare the `rnsImpl` dimension with the same flavor names, so Gradle
    // matches `:app:<x>BackendDebug` -> `:rns-host:<x>BackendDebug` by name.
    // A `missingDimensionStrategy` in `defaultConfig` would instead pin *every*
    // `:app` variant — including `pythonBackend` — to one `:rns-host` flavor,
    // silently shipping the wrong backend. Task-name ambiguity
    // (`:app:assembleNoSentryDebug`) is resolved by always qualifying the task
    // with the `rnsImpl` flavor, not by this strategy.

    // Track whether release signing is configured
    val releaseSigningConfigured =
        run {
            val keystoreFile = System.getenv("KEYSTORE_FILE")
            val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
            val keyAlias = System.getenv("KEY_ALIAS")
            val keyPassword = System.getenv("KEY_PASSWORD")

            !keystoreFile.isNullOrEmpty() &&
                !keystorePassword.isNullOrEmpty() &&
                !keyAlias.isNullOrEmpty() &&
                !keyPassword.isNullOrEmpty()
        }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                // Keystore configuration from environment variables (set in CI/CD)
                val keystoreFile = System.getenv("KEYSTORE_FILE")!!
                val keystorePassword = System.getenv("KEYSTORE_PASSWORD")!!
                val keyAlias = System.getenv("KEY_ALIAS")!!
                val keyPassword = System.getenv("KEY_PASSWORD")!!

                try {
                    // Decode base64 keystore file and save temporarily
                    val keystoreDir = file("${layout.buildDirectory.get().asFile}/keystore")
                    keystoreDir.mkdirs()
                    val decodedKeystore = file("$keystoreDir/release.keystore")

                    // Remove whitespace and newlines from base64 string before decoding
                    val cleanedKeystoreFile = keystoreFile.replace("\\s".toRegex(), "")
                    decodedKeystore.writeBytes(Base64.getDecoder().decode(cleanedKeystoreFile))

                    storeFile = decodedKeystore
                    storePassword = keystorePassword
                    this.keyAlias = keyAlias
                    this.keyPassword = keyPassword

                    println("✓ Release signing configured from environment variables")
                } catch (e: IllegalArgumentException) {
                    throw GradleException(
                        "Failed to decode KEYSTORE_FILE: ${e.message}\n" +
                            "Please regenerate the KEYSTORE_FILE secret with valid base64 encoding.\n" +
                            "To encode: base64 -w 0 your-keystore.jks",
                    )
                }
            }
        } else {
            println("⚠ Release signing not configured (missing environment variables)")
        }
    }

    buildTypes {
        release {
            // app_name is set per rnsImpl flavor (pythonBackend -> "Columba",
            // kotlinBackend -> "Columba (Kotlin)") rather than here, so the two
            // backends get distinct launcher labels in release builds.
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
            buildConfigField("Boolean", "USE_RUST", "false")
            buildConfigField("Boolean", "ENABLE_MEMORY_PROFILING", "false")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "columbatest")
            // en-XA pseudo-locale: surfaces missed hardcoded strings and
            // truncation on long translations (i18n migration verification).
            isPseudoLocalesEnabled = true
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
            buildConfigField("Boolean", "USE_RUST", "false")
            buildConfigField("Boolean", "ENABLE_MEMORY_PROFILING", "true")
            enableUnitTestCoverage = true
            enableAndroidTestCoverage = true
        }
    }

    androidResources {
        // AGP generates the LocaleConfig (res/xml + manifest android:localeConfig)
        // from the values-* resource dirs, so Android 13+ lists Columba under
        // Settings > Apps > Columba > Language with no file to maintain.
        // Do not hand-write res/xml/locale_config.xml: the build fails when both
        // mechanisms are present. The default locale lives in res/resources.properties.
        generateLocaleConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Backport java.time.* (and other Java 8+ APIs) to minSdk 24 devices.
        // reticulum-kt's AutoInterface logger touches LocalTime/LocalDateTime —
        // without desugaring this crashes with NoClassDefFoundError on Android 7.
        isCoreLibraryDesugaringEnabled = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = libs.versions.compose.get()
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/LICENSE.md"
            excludes += "/META-INF/LICENSE-notice.md"
        }
    }

    // Per-ABI APK splits: produces separate APKs for each architecture
    // Keeps download size small (~60MB each) instead of one fat APK
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86_64")
            isUniversalApk = true // Fallback APK containing all ABIs
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.maxHeapSize = "2048m"
                // CI also runs some classes apart from the shards, in a job of their own, because
                // they cannot share a fork with the rest (see ci.yml). This suffix names those
                // runs' result and report directories, so they are never mistaken for — or
                // replaced by — a shard's results written by the same Test task.
                val testTask = it
                project
                    .findProperty("testResultsSuffix")
                    ?.toString()
                    ?.takeIf { suffix -> suffix.isNotBlank() }
                    ?.let { suffix ->
                        testTask.reports.junitXml.outputLocation.set(
                            layout.buildDirectory.dir("test-results/${testTask.name}-$suffix"),
                        )
                        testTask.reports.html.outputLocation.set(
                            layout.buildDirectory.dir("reports/tests/$suffix"),
                        )
                    }
                // Restart the test JVM after at most ten classes. Reusing a fork amortizes
                // Robolectric/JVM startup cost while keeping cross-class coroutine accumulation
                // bounded. A single fork for the whole shard still hangs, and parallel forks can
                // crash Robolectric's native SQLite runtime. The Default-pool floor below remains
                // required until the teardown debt tracked in issue #1005 is resolved.
                it.setForkEvery(10)
                // Keep the kotlinx Default-dispatcher pool above the CI runner's core count so
                // Paging and other background work stay serviced under contention. Must go through
                // JAVA_TOOL_OPTIONS: AGP's Robolectric fork ignores Test.systemProperty and
                // Test.jvmArgs, but reads this environment variable at JVM bootstrap.
                val coroutinePoolFloor = maxOf(16, Runtime.getRuntime().availableProcessors())
                // Text-goldens record mode (issue #24): -PrecordTexts rewrites
                // app/src/test/resources/goldens/*.json instead of asserting. It must ride
                // JAVA_TOOL_OPTIONS because the Robolectric fork drops Test.systemProperty.
                // The value is read, not just its presence: `-PrecordTexts=false` has to
                // mean false, because a run that records reports green without ever
                // comparing, and the golden comparison that follows it proves nothing.
                // A bare `-PrecordTexts` carries an empty value, so only an explicit false
                // turns recording off — and that false has to be *emitted*, not just dropped:
                // the snapshot classes resolve `recordTexts` as a system property first and
                // fall back to the `RECORD_TEXTS` environment variable, so an absent property
                // would let `RECORD_TEXTS=true` re-enable recording behind the flag's back.
                val recordTextsValue = project.findProperty("recordTexts")?.toString()?.lowercase()
                val recordTextsArg =
                    when {
                        recordTextsValue == null -> ""
                        recordTextsValue.toBooleanStrictOrNull() == false -> "-DrecordTexts=false "
                        else -> "-DrecordTexts=true "
                    } + "-Dcolumba.test.module=app "
                it.environment(
                    "JAVA_TOOL_OPTIONS",
                    recordTextsArg +
                        "-Dkotlinx.coroutines.scheduler.core.pool.size=$coroutinePoolFloor " +
                        "-Dkotlinx.coroutines.scheduler.max.pool.size=${maxOf(32, coroutinePoolFloor * 2)}",
                )
                // Expose the test task's full runtime classpath so tests that
                // fork child JVMs (MigrationExporterOomTest) can pass it
                // explicitly; the worker's own java.class.path is not
                // reliable. Set in doFirst because input fingerprinting
                // cannot serialize a lazy classpath value.
                it.doFirst {
                    it.systemProperty(
                        "columba.test.runtimeClasspath",
                        it.classpath.joinToString(File.pathSeparator),
                    )
                }
                // Enable JaCoCo coverage for Robolectric tests
                it.extensions.configure<JacocoTaskExtension> {
                    isIncludeNoLocationClasses = true
                    // Required for Java 9+ compatibility
                    excludes = listOf("jdk.internal.*")
                }
                // Show test progress in CI logs
                it.testLogging {
                    events("passed", "skipped", "failed")
                    showStandardStreams = false
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
                // CI test sharding: distribute test classes across parallel jobs
                val shard = project.findProperty("testShard")?.toString()?.toIntOrNull()
                val total = project.findProperty("testShardTotal")?.toString()?.toIntOrNull()
                // Classes CI runs in their own JVM (see ci.yml). Keep them out of the shard
                // forks: sharing a fork with the rest of a shard leaves Paging's lazy items
                // unrendered for these Compose tests, while an isolated run is deterministic.
                val shardExcluded =
                    project
                        .findProperty("testShardExcludeClasses")
                        ?.toString()
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?: emptyList()
                if (shard != null && total != null && total > 1) {
                    val testSourceDir = project.file("src/test/java")
                    val allTestClasses =
                        project
                            .fileTree(testSourceDir) {
                                include("**/*Test.kt")
                            }.files
                            .map { f ->
                                f
                                    .relativeTo(testSourceDir)
                                    .path
                                    .replace(File.separatorChar, '.')
                                    .removeSuffix(".kt")
                            }.sorted()
                    val shardClasses = allTestClasses.filterIndexed { i, _ -> i % total == shard }
                    shardClasses
                        .filterNot { it in shardExcluded }
                        .forEach { cls -> it.filter.includeTestsMatching(cls) }
                }
            }
        }
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
    }

    sourceSets {
        getByName("test") {
            java.directories.add(rootDir.resolve("test-fixtures/src/test/java").path)
            kotlin.directories.add(rootDir.resolve("test-fixtures/src/test/java").path)
        }
        getByName("androidTest") {
            manifest.srcFile("src/androidTest/AndroidManifest.xml")
        }
    }
}

// Assign unique version codes per ABI so app stores can serve the right APK.
// Universal APK gets base versionCode; per-ABI APKs add the ABI offset to the ones place.
// This keeps ABI variants close together (e.g. 801000, 801001, 801002) so they read as
// the same release in Sentry and other tools. Safe because release builds always have
// commitCount=0, leaving the ones place free for the ABI discriminator.
val abiVersionCodes = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "x86_64" to 3)
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abiFilter =
                output.filters.find {
                    it.filterType == com.android.build.api.variant.FilterConfiguration.FilterType.ABI
                }
            if (abiFilter != null) {
                output.versionCode.set(
                    (abiVersionCodes[abiFilter.identifier] ?: 0) + (versionCodeOverride ?: versionCodeValue),
                )
            }
        }
    }
}

// Sentry Gradle Plugin configuration
sentry {
    // Auth token from environment (set in CI via GitHub secrets)
    authToken.set(System.getenv("SENTRY_AUTH_TOKEN") ?: "")
    org.set(System.getenv("SENTRY_ORG") ?: "")
    projectName.set(System.getenv("SENTRY_PROJECT") ?: "columba")

    // Only build-level symbol mappings are uploaded, never source-file contents.
    val hasAuth = !System.getenv("SENTRY_AUTH_TOKEN").isNullOrEmpty()
    autoUploadProguardMapping.set(hasAuth)
    autoUploadSourceContext.set(false)
    autoUploadNativeSymbols.set(false)

    // The core crash SDK is explicitly scoped to the sentry flavor. Auto-installation
    // would reintroduce Android collectors or add the SDK to noSentry variants.
    autoInstallation {
        enabled.set(false)
    }

    // The noSentry variants must have no SDK, generated SDK references, or mapping uploads.
    ignoredFlavors.set(setOf("noSentry"))
    ignoredVariants.set(
        setOf(
            "noSentryKotlinBackendDebug",
            "noSentryKotlinBackendRelease",
            "noSentryPythonBackendDebug",
            "noSentryPythonBackendRelease",
        ),
    )

    // Crash-only reporting: do not turn app logs, network calls or UI work into telemetry.
    tracingInstrumentation {
        enabled.set(false)
        logcat {
            enabled.set(false)
        }
    }
}

dependencies {
    // Java 8+ core library desugaring runtime (java.time backport for API < 26).
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(project(":domain"))
    implementation(project(":data"))
    implementation(project(":ui"))
    implementation(libs.lxst.kt)
    // :rns-api — the backend-seam contract (value types, sub-interfaces, AIDL).
    // Was reaching :app transitively through :reticulum until A.12 deleted that
    // module; declared directly now since :app imports network.columba.app.rns.api.*
    // throughout. :rns-host (below) still brings the peripheral types + the
    // reticulum-kt/lxmf-kt/lxst-kt/usb-serial stack via its api() edges.
    implementation(project(":rns-api"))
    implementation(project(":rns-host"))
    implementation(project(":micron"))

    // Core
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.compose.activity)
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.biometric:biometric:1.4.0")
    // Compose BOM pins androidx.graphics:graphics-path 1.0.1, whose native
    // libandroidx.graphics.path.so is NDK r25c-built and 4 KB-aligned
    // (PT_LOAD p_align 0x1000). 1.1.0 ships the same library built with r27
    // and 16 KB-aligned, as required by Play for 64-bit devices.
    implementation("androidx.graphics:graphics-path:1.1.0")

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.windowsizeclass)
    implementation(libs.compose.preview)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.markdown.renderer.code)
    implementation(project(":rns-stats"))
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.composables:icons-lucide-android:2.2.1")
    debugImplementation(libs.compose.tooling)
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Navigation
    implementation(libs.navigation)

    // Paging
    implementation(libs.paging.compose)

    // Hilt
    implementation(libs.hilt)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation)
    androidTestImplementation(libs.hilt.testing)
    kspAndroidTest(libs.hilt.compiler)

    // Coroutines
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    // DataStore
    implementation(libs.datastore)

    // Serialization (for migration export/import)
    implementation(libs.serialization.json)

    // Room
    implementation(libs.room)
    ksp(libs.room.compiler)

    // Core SDK pipeline only: integrations are set explicitly, with no broad Android
    // auto-collectors, NDK dumps, replay or performance SDKs. ANR detection and recent
    // process-exit reporting are configured by SentryCrashReporter. sentry-android-core is
    // required for SentryAndroidOptions: Sentry.init refuses plain SentryOptions on Android.
    // The noSentry flavor contains no SDK; keep autoInstallation disabled above.
    "sentryImplementation"("io.sentry:sentry-android-core:8.31.0")

    // QR Code & Camera
    implementation(libs.zxing.core)
    implementation(libs.cameraX.core)
    implementation(libs.cameraX.camera2)
    implementation(libs.cameraX.lifecycle)
    implementation(libs.cameraX.view)

    // Coil - Image loading with GIF animation support
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)

    // MessagePack - for LXMF stamp generation
    implementation("org.msgpack:msgpack-core:0.9.8")

    // MapLibre - for offline-capable maps
    implementation("org.maplibre.gl:android-sdk:13.7.1")

    // Google Play Services Location - for FusedLocationProviderClient
    implementation("com.google.android.gms:play-services-location:21.2.0")

    // Memory leak detection
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockk)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.arch.core.testing)
    testImplementation(libs.lifecycle.runtime.testing)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(libs.paging.testing)
    testImplementation(libs.test.core)
    testImplementation("androidx.test.ext:junit:1.1.5")
    testImplementation("org.json:json:20260814") // Real JSON implementation for unit tests
    // chaquopy_java is compileOnly on :rns-host (kotlinBackend flavor must not
    // pull it in). MockK reflectively subclasses KotlinBLEBridge in unit tests
    // — silently fails on the PyObject-typed setOn* callback fields when the
    // chaquopy runtime class isn't resolvable. Pulling it onto the test
    // classpath here keeps the SUT's bridge surface (PyObject fields) intact.
    testImplementation("com.chaquo.python.runtime:chaquopy_java:17.0.0")
    androidTestImplementation(libs.junit.android)
    androidTestImplementation(libs.espresso)
    // Note: mockk-android removed - requires minSdk 26 but project uses 24
    // Use real implementations or test doubles instead for instrumented tests
    androidTestImplementation(libs.coroutines.test)
    androidTestImplementation(libs.turbine)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test)
    androidTestImplementation(libs.test.services)
    androidTestUtil(libs.test.orchestrator)
}

ksp {
    arg("correctErrorTypes", "true")
}

// Task to print version info for CI/CD
tasks.register("printVersion") {
    doLast {
        println("versionName: ${android.defaultConfig.versionName}")
        println("versionCode: ${android.defaultConfig.versionCode}")
    }
}

// Convenience task: `./gradlew install` defaults to installNoSentryDebug
tasks.register("install") {
    dependsOn("installNoSentryDebug")
    description = "Installs the noSentry debug APK (shortcut for installNoSentryDebug)"
    group = "Install"
}
