plugins {
    id("com.android.application") version "9.3.3" apply false
    id("com.android.library") version "9.3.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("com.google.devtools.ksp") version "2.3.12" apply false
    id("com.google.dagger.hilt.android") version "2.61" apply false
}

tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}

// Dagger 2.61 bundles a kotlin-metadata-jvm that reads metadata up to 2.4.0, while this build
// compiles with Kotlin 2.5.0, so annotation processing would fail on every class. Same fix as
// googlebook-openfilebot, until Dagger ships a matching reader.
subprojects {
    configurations.all {
        resolutionStrategy {
            force("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
        }
    }
}
