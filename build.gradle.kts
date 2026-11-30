plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.shadow) apply false
}

subprojects {
    group = "dev.billionaire"
    version = "0.1.0"
}
