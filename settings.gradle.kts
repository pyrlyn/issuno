pluginManagement {
    repositories { gradlePluginPortal(); mavenCentral() }
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
}
rootProject.name = "issuno"
include(":issuno-core", ":issuno-mcp", ":issuno-cli")
