import dev.ruben.kfx.slang.CompileSlang

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    id("dev.ruben.kfx.slang")
}

// Only the tests need a shader, and they use the one of the sample.
val compileSlang = tasks.named<CompileSlang>("compileSlang") { shaders.setFrom(fileTree("../samples/sprites/src/commonMain/slang")) }

kotlin {
    explicitApi()
    mingwX64 { compilations.getByName("main").cinterops.create("playback") }

    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.addAll("dev.ruben.kfx.backend.KfxBackendApi", "kotlinx.cinterop.ExperimentalForeignApi")
    }
    sourceSets {
        nativeMain.dependencies {
            api(project(":kfx-core"))
            implementation(libs.volk)
        }
        nativeTest {
            kotlin.srcDir(compileSlang.flatMap { it.kotlinDirectory })
            dependencies { implementation(kotlin("test")) }
        }
    }
}
