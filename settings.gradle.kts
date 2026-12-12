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

// Foojay toolchain resolver is intentionally omitted: CI installs JDK 21
// explicitly, so resolving another plugin at settings time is unnecessary.

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io") {
      content { includeGroupByRegex("com\\.github\\.adaptech-cz.*") }
    }
  }
}

rootProject.name = "Alawni Translator"

include(":app")
