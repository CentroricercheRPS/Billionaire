import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `maven-publish`
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
    withSourcesJar()
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        freeCompilerArgs.add("-Xjdk-release=11")
    }
}

dependencies {
    api(libs.jline.terminal)
    implementation(libs.jline.terminal.jni)
    api(libs.mordant)
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.1")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}

publishing {
    publications {
        create<MavenPublication>("library") {
            from(components["java"])
            artifactId = "billionaire"
            pom {
                name.set("Billionaire")
                description.set("Rich terminal UI for Kotlin: kitty graphics protocol with a Mordant + JLine fallback")
                url.set("https://github.com/CentroricercheRPS/Billionaire")
            }
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            // In GitHub Actions GITHUB_REPOSITORY is "owner/repo"; locally the default below is used.
            val repo = System.getenv("GITHUB_REPOSITORY") ?: "CentroricercheRPS/Billionaire"
            url = uri("https://maven.pkg.github.com/$repo")
            credentials {
                // CI: the workflow's GITHUB_TOKEN. Locally: gh_user / gh_token from ~/.gradle/gradle.properties.
                username = System.getenv("GITHUB_ACTOR") ?: providers.gradleProperty("gh_user").orNull
                password = System.getenv("GITHUB_TOKEN") ?: providers.gradleProperty("gh_token").orNull
            }
        }
    }
}
