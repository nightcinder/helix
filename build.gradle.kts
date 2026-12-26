import dev.detekt.gradle.extensions.DetektExtension
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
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

// Single Gradle property (`-Phelix.abiFilters=arm64-v8a`) controls ABI selection across :app and both
// Plezy native modules; unset/blank preserves the default dual-ABI build (arm64-v8a + x86_64).
val helixAbiFilters: List<String> = providers.gradleProperty("helix.abiFilters").orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { raw ->
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty {
            throw GradleException("helix.abiFilters must name at least one ABI when set, got '$raw'")
        }
    }
    ?: listOf("arm64-v8a", "x86_64")

fun positiveIntProperty(name: String, defaultValue: Int): Int {
    val raw = providers.gradleProperty(name).orNull?.takeIf { it.isNotBlank() } ?: return defaultValue
    return raw.trim().toIntOrNull()?.takeIf { it > 0 }
        ?: throw GradleException("$name must be a positive integer when set, got '$raw'")
}

val helixCmakeCompileJobs = positiveIntProperty("helix.cmakeCompileJobs", 4)
val helixCmakeLinkJobs = positiveIntProperty("helix.cmakeLinkJobs", 2)

extra["helixAbiFilters"] = helixAbiFilters
extra["helixCmakeJobPoolArgs"] = listOf(
    "-DCMAKE_JOB_POOLS=compile=$helixCmakeCompileJobs;link=$helixCmakeLinkJobs",
    "-DCMAKE_JOB_POOL_COMPILE=compile",
    "-DCMAKE_JOB_POOL_LINK=link",
)

if (System.getProperty("os.name").lowercase().contains("win") &&
    rootDir.absolutePath.contains("OneDrive", ignoreCase = true)
) {
    val localBase = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("java.io.tmpdir"), "helix-build")
    allprojects {
        layout.buildDirectory.set(File(localBase, if (path == ":") "root" else name))
    }
}

// CI keeps no test report, so the console is all there is: print a failed test's message and stack trace in full.
// Only failures are printed (Gradle's default events), so a green run gains no lines.
subprojects {
    tasks.withType<Test>().configureEach {
        testLogging {
            exceptionFormat = TestExceptionFormat.FULL
        }
        // FULL leaves out suppressed exceptions, and that is where runTest puts what other coroutines threw.
        addTestListener(object : TestListener {
            override fun beforeSuite(suite: TestDescriptor) = Unit
            override fun afterSuite(suite: TestDescriptor, result: TestResult) = Unit
            override fun beforeTest(testDescriptor: TestDescriptor) = Unit
            override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
                result.failures.map { it.details.stacktrace }.filter { "Suppressed:" in it }.forEach { trace ->
                    val test = "${testDescriptor.className} > ${testDescriptor.name}"
                    logger.lifecycle("$test failed with suppressed exceptions:\n$trace")
                }
            }
        })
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
