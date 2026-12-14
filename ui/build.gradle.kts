plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "network.columba.app.ui"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        // :rns-host declares the `rnsImpl` dimension (kotlinBackend/pythonBackend source
        // sets that differ only in Hilt backend wiring, not public API). :ui is
        // flavorless; pin the dimension so :ui can compile against :rns-host's
        // flasher/USB value types (FlasherUiState, FlasherActions, flasher steps).
        // The main source-set API is identical across both :rns-host flavors.
        missingDimensionStrategy("rnsImpl", "kotlinBackend")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.maxHeapSize = "2048m"
                // Restart the test JVM after at most ten classes, mirroring :app:
                // Robolectric/coroutine state accumulates across classes in a single
                // fork and starves Paging differ work under memory contention
                // (issue #1005 teardown debt).
                it.setForkEvery(10)
                // Same record mode plumbing as :app (issue #24): the moved
                // semantics-snapshot tests read the `recordTexts` system property, and
                // the Robolectric fork drops Test.systemProperty, so the flag must ride
                // JAVA_TOOL_OPTIONS here too. Explicit `-PrecordTexts=false` has to
                // mean false (a bare -PrecordTexts has an empty value).
                val coroutinePoolFloor = maxOf(16, Runtime.getRuntime().availableProcessors())
                val recordTextsValue = project.findProperty("recordTexts")?.toString()?.lowercase()
                val recordTextsArg =
                    when {
                        recordTextsValue == null -> ""
                        recordTextsValue.toBooleanStrictOrNull() == false -> "-DrecordTexts=false "
                        else -> "-DrecordTexts=true "
                    }
                it.environment(
                    "JAVA_TOOL_OPTIONS",
                    recordTextsArg +
                        "-Dkotlinx.coroutines.scheduler.core.pool.size=$coroutinePoolFloor " +
                        "-Dkotlinx.coroutines.scheduler.max.pool.size=${maxOf(32, coroutinePoolFloor * 2)}",
                )
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // :data / :rns-api / :rns-host (dependencies since the map/misc and
        // flasher moves) declare core library desugaring in their AAR metadata.
        isCoreLibraryDesugaringEnabled = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
    }

}

dependencies {
    // Java 8+ core library desugaring runtime (java.time backport for API < 26).
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.windowsizeclass) // copied from app/build.gradle.kts (LocalWindowSize)
    implementation("androidx.compose.material:material-icons-extended") // copied from app/build.gradle.kts
    implementation(project(":rns-api")) // NetworkStatus for OfflineModeBanner; module dep copied from app/build.gradle.kts
    implementation(project(":rns-stats")) // InterfaceHistoryPoint + TrafficSpeedChart for InterfaceStatsScreen
    implementation(project(":data"))
    // LocationCompat (moved from :app util). androidx.fragment is excluded:
    // :app supplies a newer fragment on the runtime classpath, and the older
    // fragment POMs are not in gradle/verification-metadata.xml.
    implementation("com.google.android.gms:play-services-location:21.2.0") {
        exclude(group = "androidx.fragment", module = "fragment")
    }
    implementation(project(":micron")) // MicronDocument/Parser: NomadNet browser types + MicronPageContent
    // Copied from :app — FlasherUiState/PyxisUpdaterUiState reference rns-host flasher/USB types.
    implementation(project(":rns-host"))
    implementation(libs.compose.activity)
    implementation("androidx.biometric:biometric:1.4.0")
    implementation(libs.core.ktx)
    // Copied from :app — MessagingScreen's paging list, Coil image loading, and lifecycle collectAsStateWithLifecycle.
    implementation(libs.paging.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.lifecycle.runtime.compose)
    // Copied from :app — shared model types the migrated components take as parameters.
    implementation(project(":domain"))
    implementation(libs.lxst.kt)
    // Copied from :app — migrated components use material/lucide icons.
    implementation("com.composables:icons-lucide-android:2.2.1")
    implementation(libs.zxing.core)
    // Copied from :app — ExportCredentialPrompt (migration/export device-credential gate).
    implementation("androidx.biometric:biometric:1.4.0")
    // Copied from :app — QrScannerScreen's CameraX preview and analysis pipeline.
    implementation(libs.cameraX.core)
    implementation(libs.cameraX.camera2)
    implementation(libs.cameraX.lifecycle)
    implementation(libs.cameraX.view)
    // Copied from :app — MarkdownMessageText renders markdown via mikepenz renderer.
    implementation(libs.markdown.renderer.m3)
    implementation(libs.markdown.renderer.code)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    // The mockable android.jar stubs org.json out (returnDefaultValues), but
    // the migrated nomadnet codec tests are plain JUnit and exercise real JSON
    // round-trips; :app's runtime resolves the same classes via its Robolectric
    // classpath, so mirror that with the actual artifact.
    testImplementation("org.json:json:20240303")
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(libs.junit.android)
    testImplementation(libs.mockk)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.lifecycle.runtime.testing)
    testImplementation(libs.paging.testing)
    testImplementation(libs.test.core)
    testImplementation("androidx.test.ext:junit:1.1.5")
    debugImplementation(libs.compose.tooling)
    implementation(libs.compose.preview)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
