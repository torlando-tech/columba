plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "network.columba.app.ui"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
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
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            // Robolectric must see this module's resources (migrated component strings).
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.maxHeapSize = "2048m"
                // Text-goldens record mode: the migrated semantics-snapshot tests read
                // `recordTexts` exactly like :app's (issue #24 shape) — value-aware,
                // explicit-false-emitting, riding JAVA_TOOL_OPTIONS because the
                // Robolectric fork drops Test.systemProperty. Mirrors the :app block.
                val recordTextsValue = project.findProperty("recordTexts")?.toString()?.lowercase()
                val recordTextsArg =
                    when {
                        recordTextsValue == null -> ""
                        recordTextsValue.toBooleanStrictOrNull() == false -> "-DrecordTexts=false "
                        else -> "-DrecordTexts=true "
                    }
                it.environment(
                    "JAVA_TOOL_OPTIONS",
                    recordTextsArg,
                )
            }
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation("androidx.compose.material:material-icons-extended") // copied from app/build.gradle.kts
    implementation(project(":rns-api")) // NetworkStatus for OfflineModeBanner; module dep copied from app/build.gradle.kts
    implementation(project(":data"))
    implementation(libs.compose.activity)
    implementation(libs.core.ktx)
    // Copied from :app — shared model types the migrated components take as parameters.
    implementation(project(":domain"))
    implementation(libs.lxst.kt)
    // Copied from :app — migrated components use material/lucide icons.
    implementation("com.composables:icons-lucide-android:2.2.1")
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(libs.junit.android)
    testImplementation(libs.test.core)
    debugImplementation(libs.compose.tooling)
    implementation(libs.compose.preview)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
