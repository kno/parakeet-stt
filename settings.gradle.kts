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
        // Local Maven cache of the pinned sherpa-onnx GitHub release AAR
        // (not a remote repository). Populated and SHA-256-verified by
        // :data's downloadSherpaOnnxAar task; the directory is gitignored.
        // Declared FIRST and restricted to the sherpa group (mirrors
        // SHERPA_MAVEN_GROUP in data/build.gradle.kts) so the digest-verified
        // local copy always wins resolution for that group and no public
        // remote can shadow the pinned coordinate with a same-coordinate
        // module (F1 R1-A1).
        maven {
            url = settingsDir.resolve("sherpa-local-m2").toURI()
            content {
                includeGroup("com.k2-fsa.sherpa")
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "stt"

include(":app")
include(":domain")
include(":data")
include(":core")
