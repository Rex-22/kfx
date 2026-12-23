plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    explicitApi()
    mingwX64()
    linuxX64()
    macosArm64()

    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.add("dev.ruben.kfx.backend.KfxBackendApi")
    }
    sourceSets { commonTest.dependencies { implementation(kotlin("test")) } }
}
