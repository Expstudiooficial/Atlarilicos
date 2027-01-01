// Google's mirror of Maven Central comes first: Central itself limits busy build machines.
pluginManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2"); mavenCentral() } }
rootProject.name = "atlarilic"
include(":kit", ":shore", ":harbor", ":reef", ":tide", ":fathom", ":beacon", ":macros", ":forge", ":aluminium", ":calls", ":texts", ":planner", ":people", ":shutter", ":porthole", ":trial")
