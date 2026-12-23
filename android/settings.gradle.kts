pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "atlarilic"
include(":kit", ":shore", ":harbor", ":reef", ":tide", ":fathom", ":beacon")
