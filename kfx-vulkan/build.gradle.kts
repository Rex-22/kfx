plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    explicitApi()
    mingwX64()

    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.addAll("dev.ruben.kfx.backend.KfxBackendApi", "kotlinx.cinterop.ExperimentalForeignApi")
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    sourceSets {
        nativeMain.dependencies {
            api(project(":kfx-core"))
            implementation(libs.volk)
        }
    }
}
