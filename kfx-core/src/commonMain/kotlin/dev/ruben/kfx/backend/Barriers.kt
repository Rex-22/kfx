package dev.ruben.kfx.backend

/** The ways to use a resource that barriers tell apart. Each is a bit. */
@KfxBackendApi
public object Use {
    public const val COPY_SOURCE: Int = 1
    public const val COPY_DESTINATION: Int = 2

    /** In a vertex or a fragment shader. */
    public const val SHADER_READ: Int = 4
    public const val COLOR_TARGET: Int = 8
    public const val CPU_READ: Int = 16

    public const val WRITES: Int = COPY_DESTINATION or COLOR_TARGET
}

/** Barriers for the GPU to do together. The arrays are reused. */
@KfxBackendApi
public class BarrierList {
    private var natives = LongArray(16)
    private var uses = IntArray(48)
    public var size: Int = 0
        private set

    public fun native(index: Int): Long = natives[index]
    public fun isTexture(index: Int): Boolean = uses[index * 3] == 1

    /** The uses to wait for. It's 0 for a texture that has no content. */
    public fun from(index: Int): Int = uses[index * 3 + 1]
    public fun to(index: Int): Int = uses[index * 3 + 2]

    public fun add(native: Long, isTexture: Boolean, from: Int, to: Int) {
        if (size == natives.size) {
            natives = natives.copyOf(size * 2)
            uses = uses.copyOf(size * 6)
        }
        natives[size] = native
        uses[size * 3] = if (isTexture) 1 else 0
        uses[size * 3 + 1] = from
        uses[size * 3 + 2] = to
        size++
    }

    public fun clear() {
        size = 0
    }
}
