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
        maven("https://nexus-external.rustore.ru/repository/maven-rustore-exposed/") {
            content { includeGroupByRegex("ru[.]rustore.*"); includeGroupByRegex("com[.]vk.*") }
        }
        maven("https://developer.huawei.com/repo/") {
            content { includeGroupByRegex("com[.]huawei.*") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "sdk-android"
include(":sdk", ":sdk-android-rustore", ":sdk-android-huawei")
include(":example:app")
