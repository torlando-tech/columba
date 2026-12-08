pluginManagement {
    repositories {
        google()
        // Google's read-only GCS mirror of Maven Central, ahead of
        // mavenCentral(): a single HTTP 429 from repo.maven.apache.org makes
        // Gradle disable the ENTIRE MavenRepo, killing resolution of unrelated
        // artifacts (jacoco POM, leakcanary AAR) — the recurring CI signature on
        // `Build Python-backend E2E APK`. mavenCentral() below stays as fallback.
        // Same mirror the Robolectric dependency repo already uses (see
        // build.gradle.kts `robolectric.dependency.repo.url`).
        maven {
            name = "MavenCentralGcsMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Auto-provisions the JDK toolchain pinned in build.gradle.kts (JDK 21) so the
    // pythonBackend flavor builds regardless of the developer's default JDK — its
    // Hilt-generated Java makes javac read LXST-kt's Java 21 bytecode, which a
    // JDK <21 javac can't load. CI uses JDK 25; 21 is the local floor.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // GCS Maven Central mirror first (429-resistant); full rationale in
        // pluginManagement above. mavenCentral() remains the fallback.
        maven {
            name = "MavenCentralGcsMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2")
        }
        mavenCentral()
        maven { url = uri("https://jitpack.io") } // Reticulum-kt / LXMF-kt / LXST-kt + usb-serial-for-android
    }
}

rootProject.name = "columba"

// Opt-in composite-build override: point reticulum-kt/LXMF-kt/LXST-kt
// at a local checkout for a tight edit-build-install loop. Enable with
// e.g. `LOCAL_RETICULUM_KT=../reticulum-kt ./gradlew :app:installDebug`.
// Not committed as always-on to avoid masking the published artifact from
// CI / other developers.
System.getenv("LOCAL_RETICULUM_KT")?.let { includeBuild(it) }
// LXMF-kt + LXST-kt are published on JitPack with its single-module
// root-coord collapse: the Maven coord is `<user>:<repo>`, but the
// actual Gradle module is a subproject (lxmf-core / lxst-core). A
// plain `includeBuild` won't auto-substitute because the project
// group (`com.github.torlando-tech.LXMF-kt`) and artifact
// (`lxmf-core`) don't match the consumer-side coord
// (`com.github.torlando-tech:LXMF-kt`). We add an explicit
// dependencySubstitution to map the collapsed coord to the real
// subproject.
System.getenv("LOCAL_LXMF_KT")?.let {
    includeBuild(it) {
        dependencySubstitution {
            substitute(module("com.github.torlando-tech:LXMF-kt"))
                .using(project(":lxmf-core"))
        }
    }
}
System.getenv("LOCAL_LXST_KT")?.let {
    includeBuild(it) {
        dependencySubstitution {
            substitute(module("com.github.torlando-tech:LXST-kt"))
                .using(project(":lxst"))
        }
    }
}

include(":app")
include(":data")
include(":domain")
include(":micron")
include(":ui")
include(":rns-api")
include(":rns-ipc")
include(":rns-host")
include(":rns-backend-kt")
include(":rns-backend-py")
include(":rns-stats")
include(":detekt-rules")
include(":screenshot-tests")
