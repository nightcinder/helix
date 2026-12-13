import dev.detekt.gradle.extensions.DetektExtension
import java.io.File

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.baselineprofile) apply false
}

if (System.getProperty("os.name").lowercase().contains("win") &&
    rootDir.absolutePath.contains("OneDrive", ignoreCase = true)
) {
    val localBase = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("java.io.tmpdir"), "helix-build")
    allprojects {
        layout.buildDirectory.set(File(localBase, if (path == ":") "root" else name))
    }
}

// detekt runs on every module that has Kotlin sources. Existing findings sit in one baseline per module under
// config/detekt/, so only new findings fail `./gradlew detekt`.
listOf(":app", ":baselineprofile", ":plezy_native", ":plezy_libass").forEach { path ->
    project(path) {
        apply(plugin = "dev.detekt")
        extensions.configure<DetektExtension> {
            buildUponDefaultConfig.set(true)
            val baselineFile = rootProject.file("config/detekt/baseline-$name.xml")
            if (baselineFile.isFile) {
                baseline.set(baselineFile)
            }
        }
    }
}
