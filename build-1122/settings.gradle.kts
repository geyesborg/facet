pluginManagement {
    includeBuild("../plugins/facet-remapper")
    repositories {
        gradlePluginPortal()
        mavenCentral()
        // Dependencies of the included remapper plugin are also resolved on
        // the consuming build's plugin classpath, not only in its own build.
        exclusiveContent {
            forRepository { maven("https://maven.fabricmc.net/") }
            filter { includeGroupAndSubgroups("net.fabricmc") }
        }
        exclusiveContent {
            forRepository { maven("https://nexus.gtnewhorizons.com/repository/public/") }
            filter { includeGroupAndSubgroups("com.gtnewhorizons") }
        }
    }
    plugins {
        id("com.gtnewhorizons.retrofuturagradle") version "2.0.4"
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

require(JavaVersion.current().isCompatibleWith(JavaVersion.VERSION_25)) {
    "RetroFuturaGradle 2.0.4 requires JDK 25 or newer to run Gradle. " +
        "Also provide JDK 21 for mod compilation and JDK 8 for Minecraft preparation."
}

rootProject.name = "facet-1122"
include("forge122", "facet-vulkan", "facet-core")
project(":forge122").projectDir = file("../forge122")
project(":facet-vulkan").projectDir = file("../facet-vulkan")
project(":facet-core").projectDir = file("../facet-core")
