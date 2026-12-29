import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("ipfsmedia.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.openfilebot.vr"

    defaultConfig {
        applicationId = "app.openfilebot.vr"
        minSdk = 34
        // Horizon OS is Android 14, and the store asks immersive apps for exactly this.
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"

        // Every Quest is arm64, and the store refuses anything else.
        ndk { abiFilters += "arm64-v8a" }
    }

    // The theatres are mapped straight out of the APK, so they are stored as they are.
    androidResources {
        noCompress += "glb"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Signed only when CI provides a key; a release build without one stays unsigned rather than
    // being signed with something nobody can use again.
    val keystore = providers.environmentVariable("RELEASE_KEYSTORE_FILE").orNull?.takeIf { it.isNotBlank() }
    if (keystore != null) {
        signingConfigs {
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            // Off on purpose: the Spatial SDK and the wallet stack both look classes up by name, and
            // neither publishes rules for it that could be checked here.
            isMinifyEnabled = false
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    // foc-cache declares core library desugaring in its AAR metadata.
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }

    packaging {
        jniLibs {
            // Several native libraries here each carry their own copy of the C++ runtime.
            pickFirsts += "**/libc++_shared.so"
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/DEPENDENCIES",
                "/META-INF/INDEX.LIST",
                "/META-INF/io.netty.versions.properties",
                "/META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
            it.failOnNoDiscoveredTests = false
        }
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        optIn.addAll(
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.ui.ExperimentalComposeUiApi",
            "com.meta.spatial.core.SpatialSDKExperimentalAPI",
        )
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(project(":core-viewing"))
    implementation(project(":core-handoff"))
    implementation(project(":core-look"))

    // The app hosts the Hilt component, so every module with a binding has to be on this classpath,
    // including ones the app never touches itself.
    implementation(project(":core-domain"))
    implementation(project(":core-library"))
    implementation(project(":core-userdata"))
    implementation(project(":core-social"))
    implementation(project(":core-player"))
    implementation(project(":core-wallet"))
    implementation(project(":core-haven-aol"))
    implementation(project(":core-arkiv"))
    implementation(project(":core-collections"))
    implementation(project(":core-crypto"))
    implementation(project(":core-attestation"))
    implementation(project(":core-cache"))
    implementation(project(":core-cache-mirror"))
    implementation(project(":core-security"))

    // Rooms, panels, input. The Gradle plugin is left out: it was only ever tested with an older AGP,
    // and it is needed for custom shaders and XML components, which this app does not use.
    implementation(libs.meta.spatial.sdk.base)
    implementation(libs.meta.spatial.sdk.toolkit)
    implementation(libs.meta.spatial.sdk.vr)
    implementation(libs.meta.spatial.sdk.isdk)
    implementation(libs.meta.spatial.sdk.compose)
    implementation(libs.meta.spatial.sdk.animation)
    implementation(libs.meta.spatial.sdk.spatialaudio)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)

    implementation(libs.androidx.media3)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.session)

    // The activity passes the wallet's return link on.
    implementation(platform(libs.reown.bom))
    implementation(libs.reown.core)
    implementation(libs.reown.appkit)

    implementation(libs.foc.cache)
    implementation(libs.okhttp)
    implementation(libs.timber)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.datetime)
    implementation(libs.androidx.core.ktx)
    // core-security cancels per-wallet work on disconnect.
    implementation(libs.androidx.work.runtime)
    implementation(libs.hilt)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.engine)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.1.3")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.json)
}
