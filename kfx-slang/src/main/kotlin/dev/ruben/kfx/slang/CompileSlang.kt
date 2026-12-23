package dev.ruben.kfx.slang

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

@CacheableTask
abstract class CompileSlang : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val shaders: ConfigurableFileCollection

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    val slangVersion: String get() = SlangCompiler.VERSION

    /** Where the compiler is installed, for all projects together. */
    @get:Internal
    abstract val slangDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val kotlinDirectory: DirectoryProperty

    /** The output for each target. Only for looking at: the code that is used is part of the Kotlin files. */
    @get:OutputDirectory
    abstract val binaryDirectory: DirectoryProperty

    @TaskAction
    fun compile() {
        val kotlin = kotlinDirectory.get().asFile.also { it.deleteRecursively(); it.mkdirs() }
        val binaries = binaryDirectory.get().asFile.also { it.deleteRecursively(); it.mkdirs() }
        if (shaders.isEmpty) return
        val compiler = SlangCompiler.install(slangDirectory.get().asFile)
        for (file in shaders.files.sortedBy { it.name }) {
            try {
                // Every shader has to work everywhere, so it is compiled for all targets, also for unfinished backends.
                val reflections = SlangTarget.entries.associateWith {
                    ShaderReflection.parse(compile(compiler, file, it, binaries).readText())
                }
                val shader = reflections.getValue(SlangTarget.SpirV)
                shader.checkIndices()
                for ((target, other) in reflections) shader.checkSameLayout(other, target.id)
                shader.groups.forEachIndexed { index, group ->
                    if (group.index != index) throw ShaderException("has ${group.name} as group ${group.index}, not $index")
                }
                val name = file.nameWithoutExtension
                val code = output(binaries, name, SlangTarget.SpirV).readBytes()
                File(kotlin, "$name.kt").writeText(generateKotlin(packageName.get(), name, shader, code))
            } catch (e: ShaderException) {
                throw GradleException("${file.name}: ${e.message}", e)
            }
        }
    }

    private fun output(directory: File, name: String, target: SlangTarget) = File(directory, "$name.${target.extension}")

    /** Returns the file with the reflection data. */
    private fun compile(compiler: File, file: File, target: SlangTarget, directory: File): File {
        val name = file.nameWithoutExtension
        val reflection = File(directory, "$name.${target.extension}.json")
        val command = listOf(compiler.path, file.path, "-target", target.id, "-matrix-layout-column-major") + target.options +
            listOf("-o", output(directory, name, target).path, "-reflection-json", reflection.path)
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val messages = process.inputStream.bufferedReader().readText().trim()
        if (process.waitFor() != 0) throw ShaderException("can't be compiled to ${target.id}\n$messages")
        if (messages.isNotEmpty()) logger.warn(messages)
        return reflection
    }
}

/**
 * `VERTEX_INDEX` and `INSTANCE_INDEX` are the semantics for numbers that start at `firstVertex` and `firstInstance`.
 * Those of HLSL start at 0 for Vulkan and Metal, but not for WebGPU.
 */
private val INDICES = listOf("-DVERTEX_INDEX=SV_VulkanVertexID", "-DINSTANCE_INDEX=SV_VulkanInstanceID")

enum class SlangTarget(val id: String, val extension: String, val options: List<String>) {
    // Both entry points are in one module, so they need to keep their own names.
    SpirV("spirv", "spv", listOf("-profile", "spirv_1_6", "-fvk-use-entrypoint-name") + INDICES),

    // Direct3D has nothing like it, so there they start at 0. Its backend will have to add the first one.
    Dxil("dxil", "dxil", listOf("-profile", "sm_6_6", "-DVERTEX_INDEX=SV_VertexID", "-DINSTANCE_INDEX=SV_InstanceID")),
    Metal("metal", "metal", INDICES),
    Wgsl("wgsl", "wgsl", INDICES),
}

class ShaderException(message: String) : Exception(message)
