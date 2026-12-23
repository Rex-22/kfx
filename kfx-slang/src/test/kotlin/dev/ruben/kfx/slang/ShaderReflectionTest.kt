package dev.ruben.kfx.slang

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ShaderReflectionTest {
    private val vertex = """{"name": "vs", "stage": "vertex"}"""
    private val fragment = """{"name": "fs", "stage": "fragment"}"""

    private fun parse(entries: String, parameters: String = "") =
        ShaderReflection.parse("""{"parameters": [$parameters], "entryPoints": [$entries]}""")

    @Test fun finds_entry_points() {
        val shader = parse("$fragment, $vertex")
        assertEquals("vs" to "fs", shader.vertexEntry to shader.fragmentEntry)
    }

    @Test fun rejects_what_it_cannot_bind() {
        val error = assertFailsWith<ShaderException> { parse("$vertex, $fragment", """{"name": "camera"}""") }
        assertEquals("has the parameters camera, which aren't supported yet", error.message)
    }

    @Test fun rejects_missing_and_ambiguous_entry_points() {
        assertFailsWith<ShaderException> { parse(vertex) }
        assertFailsWith<ShaderException> { parse("$vertex, $vertex, $fragment") }
    }
}
