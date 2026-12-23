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

    /** Uses [group] as number [index]. Its uniform data starts at [uniformOffset]. */
    public fun setBindGroup(index: Int, group: Long, uniformOffset: Long) {
        val at = reserve(4)
        words[at] = SET_BIND_GROUP
        words[at + 1] = index.toLong()
        words[at + 2] = group
        words[at + 3] = uniformOffset
    }

    public fun copyBuffer(source: Long, sourceOffset: Long, destination: Long, destinationOffset: Long, bytes: Long) {
        val at = reserve(6)
        words[at] = COPY_BUFFER
        words[at + 1] = source
        words[at + 2] = sourceOffset
        words[at + 3] = destination
        words[at + 4] = destinationOffset
        words[at + 5] = bytes
    }

    /** Fills [texture] with the rows of pixels in [buffer], which follow each other without space in between. */
    public fun copyBufferToTexture(buffer: Long, offset: Long, texture: Long): Unit =
        copyTexture(COPY_BUFFER_TO_TEXTURE, buffer, offset, texture)

    /** The opposite of [copyBufferToTexture]. */
    public fun copyTextureToBuffer(texture: Long, buffer: Long, offset: Long): Unit =
        copyTexture(COPY_TEXTURE_TO_BUFFER, buffer, offset, texture)

    private fun copyTexture(command: Long, buffer: Long, offset: Long, texture: Long) {
        val at = reserve(4)
        words[at] = command
        words[at + 1] = buffer
        words[at + 2] = offset
        words[at + 3] = texture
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
        public const val SET_BIND_GROUP: Long = 3
        public const val COPY_BUFFER: Long = 4
        public const val COPY_BUFFER_TO_TEXTURE: Long = 5
        public const val COPY_TEXTURE_TO_BUFFER: Long = 6
    }
}
