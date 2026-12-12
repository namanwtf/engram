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

rootProject.name = "engram"

include(":core") // pure Kotlin: memory model, store logic, extraction, search, cards, Cosmos Link protocol (JVM-testable)
include(":app")  // Android: vault, SQLCipher, capture sources, UI, Cosmos Link provider
