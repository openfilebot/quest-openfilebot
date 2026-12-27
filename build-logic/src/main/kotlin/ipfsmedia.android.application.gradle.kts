plugins {
    id("com.android.application")
}

android {
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        // Horizon OS is Android 14; the store takes immersive apps that target 34.
        minSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
