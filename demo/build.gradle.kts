import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        freeCompilerArgs.add("-Xjdk-release=11")
    }
}

dependencies {
    implementation(project(":billionaire"))
}

application {
    mainClass.set("dev.billionaire.demo.DemoKt")
    applicationName = "billionaire-demo"
    applicationDefaultJvmArgs = listOf("-Djava.awt.headless=true", "-Dfile.encoding=UTF-8")
}

tasks.shadowJar {
    archiveBaseName.set("billionaire-demo")
    archiveClassifier.set("all")
    archiveVersion.set("")
    // Mordant registers one terminal interface per module (JNA, FFM, GraalVM): merge the service files.
    // Shadow 9 drops duplicates before transformers run, so let service files through.
    mergeServiceFiles()
    filesMatching("META-INF/services/**") { duplicatesStrategy = DuplicatesStrategy.INCLUDE }
    manifest {
        attributes(
            "Main-Class" to "dev.billionaire.demo.DemoKt",
            // JDK 22+: allow JLine/Mordant native access without warnings (ignored by older JVMs).
            "Enable-Native-Access" to "ALL-UNNAMED",
        )
    }
}
