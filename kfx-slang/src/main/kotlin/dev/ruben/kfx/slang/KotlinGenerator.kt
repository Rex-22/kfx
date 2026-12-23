package dev.ruben.kfx.slang

import dev.ruben.kfx.slang.ShaderReflection.Field
import dev.ruben.kfx.slang.ShaderReflection.Group
import dev.ruben.kfx.slang.ShaderReflection.Matrix
import dev.ruben.kfx.slang.ShaderReflection.Struct
import dev.ruben.kfx.slang.ShaderReflection.Vector
import java.util.Base64

private const val KFX = "dev.ruben.kfx"

/** An object for the shader [name], with a writer for each struct and a function that makes each bind group. */
internal fun generateKotlin(packageName: String, name: String, shader: ShaderReflection, spirv: ByteArray): String =
    buildString {
        appendLine(
            """
            // Generated from $name.slang. Do not edit.
            @file:Suppress("NOTHING_TO_INLINE", "RedundantVisibilityModifier")

            package $packageName

            public object $name : $KFX.RenderShader(
                name = "$name",
                vertexEntry = "${shader.vertexEntry}",
                fragmentEntry = "${shader.fragmentEntry}",
                groups = listOf(
            """.trimIndent(),
        )
        for (group in shader.groups) layout(group)
        appendLine("    ),")
        appendLine(") {")
        for (group in shader.groups) factory(group)
        for (struct in shader.structs.values) writer(struct)
        appendLine("    override val spirv: ByteArray")
        val code = Base64.getEncoder().encodeToString(spirv)
        appendLine("        get() = kotlin.io.encoding.Base64.decode(\"$code\")")
        appendLine("}")
    }

private fun StringBuilder.layout(group: Group) {
    // Rounded up, because some targets do and it doesn't matter to the others.
    val size = group.uniforms?.let { (it.size + 15) / 16 * 16 } ?: 0
    appendLine("        $KFX.BindGroupLayout(\"${group.name}\", ${group.index}, $size, listOf(")
    for (resource in group.resources) {
        val kind = "$KFX.ResourceKind.${resource.kind}"
        appendLine("            $KFX.BindGroupEntry(\"${resource.name}\", $kind, ${resource.binding}),")
    }
    appendLine("        )),")
}

private fun StringBuilder.factory(group: Group) {
    val parameters = group.resources.joinToString("") {
        val type = if (it.kind == ShaderReflection.ResourceKind.StorageBuffer) "Buffer" else it.kind.name
        ", ${quote(it.name)}: $KFX.$type"
    }
    val arguments = group.resources.joinToString("") { ", ${quote(it.name)}" }
    appendLine("    /** Makes the bind group `${group.name}`. */")
    appendLine("    public fun ${quote(group.name)}(device: $KFX.Device$parameters): $KFX.BindGroup =")
    appendLine("        device.bindGroup(groups[${group.index}]$arguments)")
    appendLine()
}

private fun StringBuilder.writer(struct: Struct) {
    appendLine("    /** Writes the struct `${struct.name}`. */")
    appendLine("    public value class ${struct.name}(public val memory: $KFX.UploadMemory) {")
    for (field in struct.fields) appendLine("        ${setter(field)}")
    appendLine()
    appendLine("        /** The one that is [index] places after this. */")
    appendLine("        public inline operator fun get(index: Int): ${struct.name} = ${struct.name}(memory + index * SIZE)")
    appendLine()
    appendLine("        public companion object {")
    appendLine("            /** The distance between two of these, in bytes. */")
    appendLine("            public const val SIZE: Int = ${struct.stride}")
    appendLine("        }")
    appendLine("    }")
    appendLine()
}

private fun setter(field: Field): String {
    val name = quote(field.name)
    return when (val type = field.type) {
        is Vector -> {
            val names = if (type.size == 1) listOf("value") else listOf("x", "y", "z", "w").take(type.size)
            val parameters = names.joinToString { "$it: ${type.scalar}" }
            val puts = names.withIndex().joinToString("; ") { (i, it) -> "memory.put(${field.offset + i * 4}, $it)" }
            "public inline fun $name($parameters) { $puts }"
        }
        is Matrix -> "/** The columns follow each other. */ public inline fun $name(values: FloatArray, start: Int = 0) " +
            "{ memory.put(${field.offset}, values, start, ${type.columns * 4}) }"
        is Struct -> "public inline val $name: ${type.name} get() = ${type.name}(memory + ${field.offset})"
    }
}

private val KEYWORDS = setOf(
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null",
    "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when",
    "while",
)

private fun quote(name: String) = if (name in KEYWORDS) "`$name`" else name
