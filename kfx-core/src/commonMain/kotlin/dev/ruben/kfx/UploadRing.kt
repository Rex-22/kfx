package dev.ruben.kfx

import dev.ruben.kfx.backend.Backend
import dev.ruben.kfx.backend.MemoryKind

/** Everything starts at a multiple of this. No graphics API needs more. */
private const val ALIGNMENT = 256L

/**
 * One buffer with a part for each frame that the CPU and the GPU work on at the same time. Taking memory only moves a
 * position, which goes back to the start when the frame is done.
 *
 * If it [grows], a frame that needs more gets a new buffer, which then stays.
 */
internal class UploadRing(
    private val backend: Backend,
    private val memory: MemoryKind,
    private var frameSize: Long,
    private val grows: Boolean,
) {
    private val old = RetireQueue()
    private var position = 0L
    private var end = 0L

    /** The object of the backend, or 0 if there is no memory yet. */
    var buffer: Long = 0L
        private set
    private var address = 0L

    /** Where the last memory taken starts in [buffer]. */
    var offset: Long = 0L
        private set

    init {
        if (frameSize > 0) create()
    }

    private fun create() {
        buffer = backend.createBuffer(frameSize * backend.framesInFlight, memory, memory.name)
        address = backend.mappedAddress(buffer)
    }

    fun beginFrame() {
        old.drain(backend.completedFrame) { backend.destroyBuffer(it) }
        position = backend.currentFrame % backend.framesInFlight * frameSize
        end = position + frameSize
    }

    /** Takes [size] bytes for this frame. They are in [buffer] at [offset]. */
    fun take(size: Long): UploadMemory {
        val taken = (size + ALIGNMENT - 1) / ALIGNMENT * ALIGNMENT
        if (position + taken > end) grow(taken)
        offset = position
        position += taken
        return UploadMemory(address + offset)
    }

    private fun grow(needed: Long) {
        check(grows) { "This frame binds more uniform data than fits in ${frameSize / 1024} KiB" }
        // What this frame has already taken stays in the old buffer.
        if (frameSize > 0) old.retire(buffer, backend.currentFrame)
        frameSize = maxOf(frameSize * 2, needed, 64 * 1024L)
        create()
        beginFrame()
    }

    /** The GPU has to be idle. */
    fun close() {
        old.drain(Long.MAX_VALUE) { backend.destroyBuffer(it) }
        if (frameSize > 0) backend.destroyBuffer(buffer)
    }
}
