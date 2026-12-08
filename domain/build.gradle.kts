plugins {
    id("java-library")
    kotlin("jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Coroutines
    implementation(libs.coroutines.core)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockk)
    testImplementation(libs.coroutines.test)
}

// ModuleBoundaryArchTest reads source trees outside :domain (see
// domain/src/test/.../arch/ModuleBoundaryArchTest.kt). Gradle cannot see those
// as task inputs on its own, so without these declarations the suite would be
// skipped as UP-TO-DATE whenever only other modules change — false green.
val archScannedModules = listOf(
    "app", "data", "domain", "micron", "rns-api",
    "rns-ipc", "rns-host", "rns-backend-kt", "rns-stats",
)
tasks.test {
    for (module in archScannedModules) {
        inputs.dir(rootDir.resolve(module).resolve("src"))
            .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    }
    inputs.dir(rootDir.resolve("rns-backend-py/src/main/python"))
        .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
        .optional(true)
}
