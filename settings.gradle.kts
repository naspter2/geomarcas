pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories {
    google(); mavenCentral()
    maven("https://jitpack.io") { content { includeGroup("com.github.mapsforge.mapsforge") } }
} }
rootProject.name = "GeoMarcas"
include(":app")
