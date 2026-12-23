package dev.ruben.kfx.slang

import groovy.json.JsonSlurper

/** What the generated code needs to know about a shader. */
class ShaderReflection(
    val vertexEntry: String,
    val fragmentEntry: String,
    val groups: List<Group>,
    /** The semantics of all parameters of entry points, in capitals. */
    private val semantics: Set<String> = emptySet(),
) {
    /** Every struct that Kotlin writes, by name. */
    val structs: Map<String, Struct> = buildMap {
        fun add(struct: Struct) {
            val known = put(struct.name, struct)
            if (known != null && known.layout() != struct.layout()) {
                throw ShaderException("lays out ${struct.name} in two ways: ${known.layout()} and ${struct.layout()}")
            }
            for (field in struct.fields) if (field.type is Struct) add(field.type)
        }
        for (group in groups) {
            group.uniforms?.let(::add)
            for (resource in group.resources) resource.element?.let(::add)
        }
    }

    /** Throws if the shader uses the numbers of vertices and instances whose start depends on the target. */
    fun checkIndices() {
        for ((semantic, name) in listOf("SV_VERTEXID" to "VERTEX_INDEX", "SV_INSTANCEID" to "INSTANCE_INDEX")) {
            if (semantic in semantics) throw ShaderException("uses $semantic, which differs between targets. Use $name")
        }
    }

    /** Throws if [other], for the target [name], has data in other places. The CPU writes it once for all targets. */
    fun checkSameLayout(other: ShaderReflection, name: String) {
        for ((struct, mine) in structs) {
            val theirs = other.structs[struct]?.layout()
            if (mine.layout() != theirs) {
                throw ShaderException("lays out $struct as $theirs for $name, but as ${mine.layout()} for Vulkan. Add padding")
            }
        }
        for ((mine, theirs) in groups zip other.groups) for ((a, b) in mine.resources zip theirs.resources) {
            if (a.element?.stride != b.element?.stride) {
                throw ShaderException(
                    "has elements of ${b.element?.stride} bytes in ${mine.name}.${a.name} for $name, " +
                        "but of ${a.element?.stride} for Vulkan. Add padding",
                )
            }
        }
    }

    /** A `ParameterBlock`. Its plain data is in [uniforms]. */
    class Group(val name: String, val index: Int, val uniforms: Struct?, val resources: List<Resource>)

    enum class ResourceKind { StorageBuffer, Texture, Sampler }

    /** [element] is what a buffer has many of. */
    class Resource(val name: String, val kind: ResourceKind, val binding: Int, val element: Struct?)

    sealed interface Type

    /** Up to four numbers. */
    class Vector(val scalar: String, val size: Int) : Type

    /** Columns of four floats. */
    class Matrix(val columns: Int) : Type

    /** [size] doesn't include the space after it. */
    class Struct(val name: String, val fields: List<Field>, val size: Int, val stride: Int) : Type {
        fun layout() = fields.joinToString { "${it.name} at ${it.offset}" }
    }

    class Field(val name: String, val offset: Int, val type: Type)

    companion object {
        /** Reads the output of `slangc -reflection-json`. */
        fun parse(json: String): ShaderReflection {
            @Suppress("UNCHECKED_CAST")
            val root = JsonSlurper().parseText(json) as Json
            val entries = root.list("entryPoints").groupBy({ it["stage"] }, { it["name"] as String })
            fun entry(stage: String) = entries[stage]?.singleOrNull()
                ?: throw ShaderException("needs exactly one $stage shader, but has ${entries[stage]?.size ?: 0}")
            val groups = root.list("parameters").map(::group).sortedBy { it.index }
            val semantics = root.list("entryPoints").flatMap { it.list("parameters") }.flatMap(::semantics)
            return ShaderReflection(entry("vertex"), entry("fragment"), groups, semantics.toSet())
        }

        private fun semantics(parameter: Json): List<String> {
            val fields = if ("type" in parameter) parameter.map("type").list("fields") else emptyList()
            return listOfNotNull(parameter["semanticName"] as String?) + fields.flatMap(::semantics)
        }

        private fun group(parameter: Json): Group {
            val name = parameter["name"] as String
            val type = parameter.map("type")
            if (type["kind"] != "parameterBlock") throw ShaderException("has $name outside of a ParameterBlock")
            val element = type.map("elementType")
            if (element["kind"] != "struct") throw ShaderException("needs a struct in the ParameterBlock $name")
            val (resources, data) = element.list("fields").partition { it.map("type")["kind"] in RESOURCES }
            val uniforms = if (data.isEmpty()) null else struct(element, data)
            return Group(name, parameter.map("binding").int("index"), uniforms, resources.map { resource(name, it) })
        }

        private val RESOURCES = setOf("resource", "samplerState")

        private fun resource(group: String, field: Json): Resource {
            val name = field["name"] as String
            val type = field.map("type")
            val shape = type["baseShape"]
            val kind = when {
                type["kind"] == "samplerState" -> ResourceKind.Sampler
                type["access"] != null -> null
                shape == "structuredBuffer" -> ResourceKind.StorageBuffer
                shape == "texture2D" && type["array"] != true && type["multisample"] != true -> ResourceKind.Texture
                else -> null
            } ?: throw ShaderException("has $group.$name, which is a kind of resource that isn't supported yet")
            val element = if (kind == ResourceKind.StorageBuffer) type.map("resultType") else null
            if (element != null && element["kind"] != "struct") {
                throw ShaderException("needs a struct as the element of $group.$name")
            }
            // Metal has no index, but an offset in the argument buffer.
            val binding = (field.map("binding")["index"] as? Int) ?: -1
            return Resource(name, kind, binding, element?.let { struct(it, it.list("fields")) })
        }

        private fun struct(type: Json, fields: List<Json>): Struct {
            val name = type["name"] as String
            val parsed = fields.map { field ->
                val fieldName = field["name"] as String
                Field(fieldName, field.map("binding").int("offset"), type("$name.$fieldName", field.map("type")))
            }
            // For a struct with resources too, Metal has their place in the size.
            val size = parsed.maxOfOrNull { it.offset + size(it.type) } ?: 0
            val uniform = type.list("sizes").first { it["kind"] == "uniform" }
            val alignment = uniform.int("alignment")
            return Struct(name, parsed, size, (uniform.int("value") + alignment - 1) / alignment * alignment)
        }

        private fun size(type: Type) = when (type) {
            is Vector -> type.size * 4
            is Matrix -> type.columns * 16
            is Struct -> type.stride
        }

        private val SCALARS = mapOf("float32" to "Float", "int32" to "Int", "uint32" to "UInt")

        private fun type(name: String, type: Json): Type {
            fun scalar(type: Json) = SCALARS[type["scalarType"]]
            return when (type["kind"]) {
                "scalar" -> scalar(type)?.let { Vector(it, 1) }
                "vector" -> scalar(type.map("elementType"))?.let { Vector(it, type.int("elementCount")) }
                "matrix" -> Matrix(type.int("columnCount"))
                    .takeIf { type.int("rowCount") == 4 && scalar(type.map("elementType")) == "Float" }
                "struct" -> struct(type, type.list("fields"))
                else -> null
            } ?: throw ShaderException("has $name, which is of a type that isn't supported yet")
        }

        @Suppress("UNCHECKED_CAST")
        private fun Map<String, Any?>.map(key: String) = this[key] as Json

        @Suppress("UNCHECKED_CAST")
        private fun Map<String, Any?>.list(key: String) = this[key] as? List<Json> ?: emptyList()

        private fun Map<String, Any?>.int(key: String) = this[key] as Int
    }
}

private typealias Json = Map<String, Any?>
