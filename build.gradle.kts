plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.shadow) apply false
}

subprojects {
    group = "dev.ktui"
    version = "0.1.0"
}
