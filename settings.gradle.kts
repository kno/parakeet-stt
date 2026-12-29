// Root settings: module graph + repository configuration (AGENTS.md §2).
// :domain and :core are pure Kotlin/JVM; :data and :app are Android modules.
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Local Maven cache of the pinned sherpa-onnx GitHub release AAR
        // (not a remote repository). Populated and SHA-256-verified by
        // :data's downloadSherpaOnnxAar task; the directory is gitignored.
        maven {
            url = settingsDir.resolve("sherpa-local-m2").toURI()
        }
    }
}

rootProject.name = "stt"

include(":app")
include(":domain")
include(":data")
include(":core")
