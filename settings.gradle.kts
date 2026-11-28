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
    }
}

rootProject.name = "cliente-agentes-ia"

include(
    ":app",
    ":core:model",
    ":core:tools",
    ":core:network",
    ":core:common",
    ":core:security",
    ":feature-chat",
    ":feature-voice",
    ":feature-settings",
    ":tool-device",
    ":tool-location",
    ":tool-apps",
    ":tool-audio",
    ":tool-camera",
    ":tool-accessibility",
)
