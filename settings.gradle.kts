pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Plezy embedded (media-plezy): Flutter module AARs from `flutter build aar` and the Flutter engine artifacts.
        val plezyRepoPath = providers.gradleProperty("helix.plezyRepo").orNull?.takeIf { it.isNotBlank() }
            ?: "media-plezy/build/host/outputs/repo"
        val plezyRepoDir = java.io.File(plezyRepoPath).let { if (it.isAbsolute) it else java.io.File(rootDir, plezyRepoPath) }
        maven { url = plezyRepoDir.toURI() }
        maven { url = uri("https://storage.googleapis.com/download.flutter.io") }
        // mpv-android AAR pinned by media-plezy/mpv-build.lock.json.
        exclusiveContent {
            forRepository {
                ivy {
                    name = "mpv-build"
                    url = uri("https://github.com/edde746/mpv-build/releases/download/binaries-f78e66727714")
                    patternLayout { artifact("[artifact]-[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("edde746", "mpv-android") }
        }
    }
}

rootProject.name = "ProjectHelix"
include(":app")
include(":baselineprofile")
include(":xr_extensions_stubs")
include(":plezy_native")
project(":plezy_native").projectDir = file("media-plezy/native/plezy_native")
include(":plezy_libass")
project(":plezy_libass").projectDir = file("media-plezy/native/libass")
