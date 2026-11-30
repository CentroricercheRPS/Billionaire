plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.shadow) apply false
}

subprojects {
    group = "dev.billionaire"
    // CI passes -PreleaseVersion=<tag without the leading "v">; local builds are snapshots.
    version = providers.gradleProperty("releaseVersion").getOrElse("0.1.0-SNAPSHOT")
}
