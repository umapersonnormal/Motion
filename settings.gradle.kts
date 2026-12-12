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
rootProject.name = "KineTrace"
include(":mocap-core")
project(":mocap-core").projectDir = file("core")
include(":app")
include(":mmd-core")
project(":mmd-core").projectDir = file("mmd/core")
include(":mmd-app")
project(":mmd-app").projectDir = file("mmd/app")
