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

// Huawei's libraries are only in its own repository. Its address comes from ads.properties
// (gitignored), so that whoever builds the free app never has to trust it.
val huaweiRepo: String? = file("ads.properties")
    .takeIf { it.exists() }
    ?.let { file -> java.util.Properties().apply { file.inputStream().use(::load) } }
    ?.getProperty("huaweiRepo")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        huaweiRepo?.let { address ->
            maven(address) { content { includeGroupByRegex("com\\.huawei\\..*") } }
        }
    }
}

rootProject.name = "PaperCript"
include(":app")
