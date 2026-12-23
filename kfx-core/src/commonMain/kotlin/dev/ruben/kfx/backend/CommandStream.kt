package dev.ruben.kfx.backend

/**
 * The commands of a pass. They are recorded first, because barriers have to come before the pass, but only its commands
 * tell which are needed. The array is reused, so recording makes no objects.
 */
@KfxBackendApi
public class CommandStream {
    /** Each command is its number, followed by its arguments. */
    public var words: LongArray = LongArray(256)
        private set
    public var size: Int = 0
        private set

    public fun clear() {
        size = 0
    }

    public fun setPipeline(native: Long) {
        val at = reserve(2)
        words[at] = SET_PIPELINE
        words[at + 1] = native
    }

    public fun draw(vertices: Int, instances: Int, firstVertex: Int, firstInstance: Int) {
        val at = reserve(3)
        words[at] = DRAW
        words[at + 1] = pack(vertices, instances)
        words[at + 2] = pack(firstVertex, firstInstance)
    }

    private fun reserve(count: Int): Int {
        val at = size
        size += count
        if (size > words.size) words = words.copyOf(words.size * 2)
        return at
    }

    private fun pack(low: Int, high: Int) = high.toLong() shl 32 or (low.toLong() and 0xFFFFFFFF)

    public companion object {
        public const val SET_PIPELINE: Long = 1
        public const val DRAW: Long = 2
    }
}
