package dev.ruben.kfx.slang

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Compiles the shaders in `src/commonMain/slang` with a pinned version of Slang, and generates a Kotlin object for each.
 * Add the `compileSlang` task as a source directory of the source set that uses them.
 */
class SlangPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.tasks.register("compileSlang", CompileSlang::class.java) { task ->
            task.group = "build"
            task.description = "Compiles Slang shaders for every backend, and generates Kotlin for them."
            task.shaders.from(project.fileTree("src/commonMain/slang") { it.include("**/*.slang") })
            task.slangDirectory.set(project.gradle.gradleUserHomeDir.resolve("kfx/slang"))
            task.packageName.convention("shaders")
            task.kotlinDirectory.convention(project.layout.buildDirectory.dir("generated/slang/kotlin"))
            task.binaryDirectory.convention(project.layout.buildDirectory.dir("slang"))
        }
    }
}
