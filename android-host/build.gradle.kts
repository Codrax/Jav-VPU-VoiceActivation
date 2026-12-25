// The module's Android host (engine owner, platform pieces): used by this repo's app and bundled by the Javy app.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "jav.va.host"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    // The wake word / VAD models (shared with the desktop build): ../models is packaged as assets.
    sourceSets.getByName("main").assets.directories.add(rootProject.file("models").absolutePath)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin { jvmToolchain(21) }

dependencies {
    api(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.coroutines.android)
}
