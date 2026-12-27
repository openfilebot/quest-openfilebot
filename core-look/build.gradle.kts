plugins {
    id("ipfsmedia.android.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.openfilebot.vr.look"
}

dependencies {
    implementation(project(":core-handoff"))
}
