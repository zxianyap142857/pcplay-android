// PCPlay YU-RIS add-on. Built by .github/workflows/yuris-addon.yml after
// addons/yuris/apply-overlay.sh has added yuris-kernel's game screen and
// engine library; this folder alone does not build.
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

rootProject.name = "PCPlayYurisAddon"
include(":app")
