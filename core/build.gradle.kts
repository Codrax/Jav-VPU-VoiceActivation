plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)

    jvm()

    android {
        namespace = "jav.va.core"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.coroutines.core)
            api(libs.serialization.json)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.content.negotiation)
            implementation(libs.ktor.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
        // ONNX Runtime has the same Java API (ai.onnxruntime) on desktop JVM and Android,
        // so the ONNX-backed detectors live in one folder compiled into both targets.
        jvmMain {
            kotlin.srcDir("src/onnxShared/kotlin")
            dependencies { api(libs.onnxruntime.jvm) }
        }
        getByName("androidMain") {
            kotlin.srcDir("src/onnxShared/kotlin")
            dependencies { api(libs.onnxruntime.android) }
        }
    }
}
