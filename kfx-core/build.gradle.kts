plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    explicitApi()
    mingwX64()
    linuxX64()
    macosArm64()

    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.addAll("dev.ruben.kfx.backend.KfxBackendApi", "kotlinx.cinterop.ExperimentalForeignApi")
    }
    sourceSets { commonTest.dependencies { implementation(kotlin("test")) } }
}
