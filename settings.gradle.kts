rootProject.name = "Jav-VPU-VoiceActivation"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":core", ":debug-ui", ":app-desktop")
// Linux installer (Jav-Javy/installer): -Pjav.desktopOnly=true builds the PC app with no Android SDK / NDK.
if (providers.gradleProperty("jav.desktopOnly").orNull != "true") include(":app-android", ":android-host")
