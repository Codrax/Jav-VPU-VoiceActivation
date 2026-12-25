import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core"))
    implementation(project(":debug-ui"))
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17")
}

compose.desktop {
    application {
        mainClass = "jav.va.desktop.MainKt"
        // `./gradlew :app-desktop:run` runs from the repo root so ./models resolves.
        args += listOf("--models", rootProject.file("models").absolutePath)
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Msi)
            packageName = "jav-voice-activation"
            packageVersion = "0.1.0"
        }
    }
}

// Same as `run`, but with the realtime debug window.
tasks.register<JavaExec>("runDebug") {
    group = "application"
    description = "Run voice activation with the debug UI"
    val runTask = tasks.named<JavaExec>("run")
    dependsOn("jar")
    mainClass.set("jav.va.desktop.MainKt")
    classpath = sourceSets["main"].runtimeClasspath
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    args("--models", rootProject.file("models").absolutePath, "--debug-ui")
    workingDir = rootProject.projectDir
}

// Prints the runtime classpath, for running the app with plain `java` (scripts, tests).
tasks.register("printClasspath") {
    val cp = sourceSets["main"].runtimeClasspath
    val jar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    dependsOn("jar")
    doLast { println((listOf(jar.get().asFile) + cp.files).joinToString(":")) }
}
