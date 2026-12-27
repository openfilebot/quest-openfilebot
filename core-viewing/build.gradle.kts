plugins {
    id("ipfsmedia.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.openfilebot.vr.viewing"
}

dependencies {
    implementation(project(":core-security"))
    implementation(project(":core-wallet"))
    implementation(libs.kotlinx.coroutines)
    implementation(libs.timber)
    implementation(libs.hilt)
    ksp(libs.hilt.compiler)
    // Real org.json on the JVM test classpath: android.jar stubs throw RuntimeException("Stub!").
    testImplementation(libs.json)
}
