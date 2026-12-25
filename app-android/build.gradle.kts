plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "jav.va.android"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "jav.voiceactivation"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "Jav VA (debug)")
        }
        release {
            isMinifyEnabled = false
            resValue("string", "app_name", "Jav Voice Activation")
            // TODO: real signing config. Debug key for now so the APK installs.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { resValues = true }

    // Models are shared with the desktop build: ../models is packaged as assets.
    sourceSets.getByName("main").assets.directories.add(rootProject.file("models").absolutePath)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources.excludes += listOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/*.kotlin_module")
    }
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.coroutines.android)
    // Release builds ship without Compose or the debug UI.
    debugImplementation(project(":debug-ui"))
    debugImplementation(libs.androidx.activity.compose)
    // The Compose compiler plugin needs the runtime on the classpath even when no composables exist.
    releaseCompileOnly(libs.compose.runtime)
}
