plugins {
    alias(libs.plugins.kotlin.multiplatform)
    id("dev.ruben.kfx.slang")
}

kotlin {
    mingwX64 { binaries.executable() }

    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.addAll(
            "kotlin.ExperimentalStdlibApi", "kotlin.experimental.ExperimentalNativeApi",
            "kotlin.native.runtime.NativeRuntimeApi", "kotlinx.cinterop.ExperimentalForeignApi",
        )
    }
    sourceSets {
        mingwX64Main {
            kotlin.srcDir(tasks.named<dev.ruben.kfx.slang.CompileSlang>("compileSlang").flatMap { it.kotlinDirectory })
            dependencies { implementation(project(":kfx-vulkan")) }
        }
    }
}
