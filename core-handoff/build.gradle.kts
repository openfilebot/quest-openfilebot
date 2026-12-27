plugins {
    id("ipfsmedia.android.library")
}

android {
    namespace = "app.openfilebot.vr.handoff"
}

dependencies {
    implementation(libs.zxing.core)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.timber)
}
