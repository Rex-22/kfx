// It makes writes more than four times as fast on Kotlin/Native, see DESIGN.md.
@file:Suppress("NOTHING_TO_INLINE")

package dev.ruben.kfx

import kotlinx.cinterop.*
import platform.posix.memcpy

// Indexing a CPointer instead takes more than 20 times as long, see DESIGN.md.
@PublishedApi
internal actual inline fun putFloat(address: Long, value: Float) {
    interpretPointed<FloatVar>(nativeNullPtr + address).value = value
}

@PublishedApi
internal actual inline fun putInt(address: Long, value: Int) {
    interpretPointed<IntVar>(nativeNullPtr + address).value = value
}

internal actual fun putFloats(address: Long, values: FloatArray, start: Int, count: Int) {
    values.usePinned { memcpy(address.toCPointer<FloatVar>(), it.addressOf(start), (count * 4L).convert()) }
}

internal actual fun putBytes(address: Long, bytes: ByteArray) {
    bytes.usePinned { memcpy(address.toCPointer<ByteVar>(), it.addressOf(0), bytes.size.convert()) }
}

internal actual fun getBytes(address: Long, size: Int): ByteArray = address.toCPointer<ByteVar>()!!.readBytes(size)
