pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "9.3.3"
        id("com.android.library") version "9.3.3"
        id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
        id("com.google.devtools.ksp") version "2.3.12"
        id("com.google.dagger.hilt.android") version "2.61"
    }
}

dependencyResolutionManagement {
    repositories {
        // foc-cache is published here by CI from its own repository (see .github/workflows).
        mavenLocal()
        google()
        mavenCentral()
        // Reown (WalletConnect) pulls a few transitive artifacts from JitPack.
        maven(url = "https://jitpack.io")
    }
}

rootProject.name = "quest-openfilebot"

include(":app")

// Written for this app.
include(":core-viewing")
include(":core-handoff")
include(":core-look")

// Copied: retrieval, unlock, cache, playback, library.
include(":core-domain")
include(":core-wallet")
include(":core-haven-aol")
include(":core-arkiv")
include(":core-collections")
include(":core-crypto")
include(":core-attestation")
include(":core-cache")
include(":core-cache-mirror")
include(":core-security")
include(":core-library")
include(":core-userdata")
include(":core-social")
include(":core-player")

includeBuild("build-logic")
