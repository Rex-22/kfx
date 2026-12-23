import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-gradle-plugin`
}

group = "dev.ruben.kfx"
version = "0.1.0-SNAPSHOT"

// Gradle can run on a JVM that is older than the one that builds this.
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

dependencies { testImplementation(kotlin("test")) }

gradlePlugin {
    plugins.create("slang") {
        id = "dev.ruben.kfx.slang"
        implementationClass = "dev.ruben.kfx.slang.SlangPlugin"
    }
}
