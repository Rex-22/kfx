plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    mingwX64()

    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.addAll(
            "kotlin.ExperimentalStdlibApi", "kotlin.native.runtime.NativeRuntimeApi",
            "kotlinx.cinterop.ExperimentalForeignApi",
        )
    }
    sourceSets { mingwX64Main.dependencies { api(project(":kfx-vulkan")) } }
}
