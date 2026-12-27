plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("app.cash.paparazzi")
}

android {
    namespace = "network.columba.app.screenshot"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
}

dependencies {
    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.preview)

    // Testing
    testImplementation(libs.junit)

    // The shared :ui module carries the real app composables (ColumbaTheme,
    // MessageInputBar, ...), so screenshots render production code, not samples.
    // Test-only scope: :ui's AAR declares core library desugaring, which this
    // module does not enable; keeping :ui off the main classpath avoids
    // coupling the screenshot AAR to that requirement.
    testImplementation(project(":ui"))
}
