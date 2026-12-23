// It makes writes more than four times as fast on Kotlin/Native, see DESIGN.md.
@file:Suppress("NOTHING_TO_INLINE")

package dev.ruben.kfx

/**
 * Memory that the GPU can read, valid until the end of the frame. The writers that the Slang plugin generates use this.
 *
 * It isn't checked whether a write is inside of the memory. Reading isn't possible because it can be very slow.
 */
public value class UploadMemory(@PublishedApi internal val address: Long) {
    public inline operator fun plus(bytes: Int): UploadMemory = UploadMemory(address + bytes)

    public inline fun put(offset: Int, value: Float): Unit = putFloat(address + offset, value)
    public inline fun put(offset: Int, value: Int): Unit = putInt(address + offset, value)
    public inline fun put(offset: Int, value: UInt): Unit = putInt(address + offset, value.toInt())

    public fun put(offset: Int, values: FloatArray, start: Int = 0, count: Int = values.size - start) {
        require(start >= 0 && count >= 0 && start + count <= values.size) { "$count values from $start aren't there" }
        if (count > 0) putFloats(address + offset, values, start, count)
    }

    public fun put(offset: Int, bytes: ByteArray) {
        if (bytes.isNotEmpty()) putBytes(address + offset, bytes)
    }
}

@PublishedApi
internal expect inline fun putFloat(address: Long, value: Float)

@PublishedApi
internal expect inline fun putInt(address: Long, value: Int)

internal expect fun putFloats(address: Long, values: FloatArray, start: Int, count: Int)

internal expect fun putBytes(address: Long, bytes: ByteArray)

internal expect fun getBytes(address: Long, size: Int): ByteArray
