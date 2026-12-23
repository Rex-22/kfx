package dev.ruben.kfx

import dev.ruben.kfx.backend.BarrierList
import dev.ruben.kfx.backend.CommandStream
import dev.ruben.kfx.backend.MemoryKind
import dev.ruben.kfx.backend.Use

/**
 * Collects copies with the barriers that they need. As long as they don't depend on each other they form one batch: first
 * all of the barriers, then all of the copies. The barriers of a render pass are a batch too.
 */
internal class Recorder(private val device: Device) {
    val bufferUses = UseTracker(hasLayout = false)
    val textureUses = UseTracker(hasLayout = true)
    val copies = CommandStream()
    val staging = UploadRing(device.backend, MemoryKind.Staging, 0, grows = true)
    private val barriers = BarrierList()
    private var batch = 1L

    /** In a pass, everything is used at once. So nothing can be used in two ways that need a barrier in between. */
    private var isInPass = false

    fun beginFrame() = staging.beginFrame()

    fun useBuffer(index: Int, use: Int) = use(bufferUses, device.buffers, index, use, isTexture = false)

    fun useTexture(index: Int, use: Int) = use(textureUses, device.textures, index, use, isTexture = true)

    private fun use(uses: UseTracker, pool: ResourcePool, index: Int, use: Int, isTexture: Boolean) {
        val from = uses.barrierFor(index, use)
        if (from != UseTracker.NONE) {
            if (uses.isInBatch(index, batch)) {
                check(!isInPass) { "${pool.describe(index)} is used in two ways in the same pass" }
                flush()
            }
            barriers.add(pool.native(index), isTexture, from, use)
        }
        uses.use(index, use, batch)
    }

    fun beginPass() {
        flush()
        isInPass = true
    }

    fun endPass() {
        isInPass = false
        flush()
    }

    /** Ends the batch. */
    fun flush() {
        isInPass = false
        if (barriers.size > 0) device.backend.barriers(barriers)
        if (copies.size > 0) device.backend.copy(copies)
        barriers.clear()
        copies.clear()
        batch++
    }

    /** Copies [size] bytes to [buffer], which the caller writes to the memory that this returns. */
    fun writeBuffer(buffer: Buffer, offset: Long, size: Long): UploadMemory {
        val index = device.buffers.index(buffer.handle)
        require(offset >= 0 && size > 0 && offset + size <= device.bufferSizes[index]) {
            "${device.buffers.describe(index)} has ${device.bufferSizes[index]} bytes, not $size from $offset"
        }
        require(offset % 4 == 0L && size % 4 == 0L) { "Buffers are written in steps of 4 bytes" }
        useBuffer(index, Use.COPY_DESTINATION)
        val memory = staging.take(size)
        copies.copyBuffer(staging.buffer, staging.offset, device.buffers.native(index), offset, size)
        return memory
    }

    fun writeTexture(texture: Texture): UploadMemory {
        val index = device.textures.index(texture.handle)
        val info = device.textureInfos[index]!!
        useTexture(index, Use.COPY_DESTINATION)
        val memory = staging.take(info.width.toLong() * info.height * info.format.bytesPerPixel)
        copies.copyBufferToTexture(staging.buffer, staging.offset, device.textures.native(index))
        return memory
    }

    fun close() = staging.close()
}
