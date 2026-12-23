pluginManagement {
    includeBuild("kfx-slang")
    repositories { gradlePluginPortal(); mavenCentral() }
}
dependencyResolutionManagement { repositories { mavenCentral() } }

rootProject.name = "kfx"

include(":kfx-core", ":kfx-vulkan", ":samples:common", ":samples:sprites", ":samples:triangle")
