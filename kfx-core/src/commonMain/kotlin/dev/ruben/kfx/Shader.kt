package dev.ruben.kfx

/** A vertex and a fragment shader. The Slang plugin generates these. */
public abstract class RenderShader(
    public val name: String,
    public val vertexEntry: String,
    public val fragmentEntry: String,
    /** The one at index N belongs to group N. */
    public val groups: List<BindGroupLayout> = emptyList(),
) {
    public abstract val spirv: ByteArray
}

/** What a `ParameterBlock` of a shader has. The Slang plugin generates these. */
public class BindGroupLayout(
    public val name: String,
    public val index: Int,
    /** The size of the plain data, or 0 if there is none. It's always at binding 0, and given when binding the group. */
    public val uniformSize: Int,
    public val entries: List<BindGroupEntry>,
)

public class BindGroupEntry(public val name: String, public val kind: ResourceKind, public val binding: Int)

public enum class ResourceKind { StorageBuffer, Texture, Sampler }
