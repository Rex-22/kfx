package dev.ruben.kfx.slang

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ShaderReflectionTest {
    private val vertex = """{"name": "vs", "stage": "vertex"}"""
    private val fragment = """{"name": "fs", "stage": "fragment"}"""

    private fun parse(entries: String, parameters: String = "") =
        ShaderReflection.parse("""{"parameters": [$parameters], "entryPoints": [$entries]}""")

    private val float = """{"kind": "scalar", "scalarType": "float32"}"""

    private fun field(name: String, type: String, offset: Int) =
        """{"name": "$name", "type": $type, "binding": {"kind": "uniform", "offset": $offset}}"""

    /** A block with a scale, and a buffer of points whose second field is at [offset]. */
    private fun block(offset: Int, size: Int = 16): String {
        val vector = """{"kind": "vector", "elementCount": 2, "elementType": $float}"""
        val point = """{"kind": "struct", "name": "Point", "fields": [${field("in", vector, 0)}, ${field("size", float, offset)}],
            "sizes": [{"kind": "uniform", "value": $size, "alignment": 4}]}"""
        val buffer = """{"name": "points", "binding": {"kind": "descriptorTableSlot", "index": 1},
            "type": {"kind": "resource", "baseShape": "structuredBuffer", "resultType": $point}}"""
        return """{"name": "scene", "binding": {"index": 0}, "type": {"kind": "parameterBlock", "elementType":
            {"kind": "struct", "name": "Scene", "fields": [${field("scale", float, 0)}, $buffer],
            "sizes": [{"kind": "uniform", "value": 4, "alignment": 16}]}}}"""
    }

    private val entries = "$vertex, $fragment"

    @Test fun finds_entry_points() {
        val shader = parse("$fragment, $vertex")
        assertEquals("vs" to "fs", shader.vertexEntry to shader.fragmentEntry)
    }

    @Test fun rejects_missing_and_ambiguous_entry_points() {
        assertFailsWith<ShaderException> { parse(vertex) }
        assertFailsWith<ShaderException> { parse("$vertex, $vertex, $fragment") }
    }

    @Test fun rejects_indices_that_differ_between_targets() {
        fun shader(semantic: String) = parse(
            """{"name": "vs", "stage": "vertex", "parameters": [{"name": "input", "type": {"kind": "struct", "fields":
                [{"name": "i", "semanticName": "$semantic"}]}}]}, $fragment""",
        )
        shader("SV_VULKANINSTANCEID").checkIndices()
        assertFailsWith<ShaderException> { shader("SV_INSTANCEID").checkIndices() }
    }

    @Test fun rejects_parameters_outside_of_a_block() {
        val error = assertFailsWith<ShaderException> {
            parse(entries, """{"name": "camera", "type": {"kind": "constantBuffer"}}""")
        }
        assertEquals("has camera outside of a ParameterBlock", error.message)
    }

    @Test fun generates_writers_and_groups() {
        val code = generateKotlin("shaders", "Points", parse(entries, block(offset = 8)), byteArrayOf(1, 2, 3))
        assertContains(code, """BindGroupLayout("scene", 0, 16, listOf(""")
        assertContains(code, """BindGroupEntry("points", dev.ruben.kfx.ResourceKind.StorageBuffer, 1)""")
        assertContains(code, "fun scene(device: dev.ruben.kfx.Device, points: dev.ruben.kfx.Buffer)")
        assertContains(code, "fun `in`(x: Float, y: Float) { memory.put(0, x); memory.put(4, y) }")
        assertContains(code, "fun size(value: Float) { memory.put(8, value) }")
        assertContains(code, "const val SIZE: Int = 16")
        assertContains(code, """decode("AQID")""")
    }

    @Test fun rejects_layouts_that_differ_between_targets() {
        val shader = parse(entries, block(offset = 8))
        shader.checkSameLayout(parse(entries, block(offset = 8)), "metal")
        val moved = assertFailsWith<ShaderException> { shader.checkSameLayout(parse(entries, block(offset = 12)), "metal") }
        assertEquals(
            "lays out Point as in at 0, size at 12 for metal, but as in at 0, size at 8 for Vulkan. Add padding",
            moved.message,
        )
        assertFailsWith<ShaderException> { shader.checkSameLayout(parse(entries, block(offset = 8, size = 12)), "dxil") }
    }
}
