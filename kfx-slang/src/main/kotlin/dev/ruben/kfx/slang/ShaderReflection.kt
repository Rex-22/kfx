package dev.ruben.kfx.slang

import groovy.json.JsonSlurper
import java.util.Base64

/** What the generated code needs to know about a shader. */
class ShaderReflection(val vertexEntry: String, val fragmentEntry: String) {
    companion object {
        /** Reads the output of `slangc -reflection-json`. */
        fun parse(json: String): ShaderReflection {
            @Suppress("UNCHECKED_CAST")
            val root = JsonSlurper().parseText(json) as Map<String, Any?>
            val parameters = root.maps("parameters").map { it["name"] }
            if (parameters.isNotEmpty()) {
                throw ShaderException("has the parameters ${parameters.joinToString()}, which aren't supported yet")
            }
            val entries = root.maps("entryPoints").groupBy({ it["stage"] }, { it["name"] as String })
            fun entry(stage: String) = entries[stage]?.singleOrNull()
                ?: throw ShaderException("needs exactly one $stage shader, but has ${entries[stage]?.size ?: 0}")
            return ShaderReflection(entry("vertex"), entry("fragment"))
        }

        @Suppress("UNCHECKED_CAST")
        private fun Map<String, Any?>.maps(key: String) = this[key] as? List<Map<String, Any?>> ?: emptyList()
    }
}

internal fun generateKotlin(packageName: String, name: String, shader: ShaderReflection, spirv: ByteArray) = """
    |// Generated from $name.slang. Do not edit.
    |package $packageName
    |
    |public object $name : dev.ruben.kfx.RenderShader(
    |    name = "$name",
    |    vertexEntry = "${shader.vertexEntry}",
    |    fragmentEntry = "${shader.fragmentEntry}",
    |) {
    |    override val spirv: ByteArray
    |        get() = kotlin.io.encoding.Base64.decode("${Base64.getEncoder().encodeToString(spirv)}")
    |}
    |""".trimMargin()
