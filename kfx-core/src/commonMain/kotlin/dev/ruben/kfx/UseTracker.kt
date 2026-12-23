package dev.ruben.kfx

import dev.ruben.kfx.backend.Use

/**
 * Knows how each resource was last used, and so what the GPU has to wait for before it's used in another way.
 *
 * With [hasLayout], as for textures, each use needs the resource in another layout. So going from one kind of reading to
 * another needs a barrier too, and what was never written can't be used without one.
 */
internal class UseTracker(private val hasLayout: Boolean) {
    private var writes = IntArray(8)
    private var reads = IntArray(8)
    private var batches = LongArray(8)

    /** Forgets what was in [slot] before. */
    fun reset(slot: Int) {
        if (slot >= writes.size) {
            val size = maxOf(slot + 1, writes.size * 2)
            writes = writes.copyOf(size)
            reads = reads.copyOf(size)
            batches = batches.copyOf(size)
        }
        writes[slot] = 0
        reads[slot] = 0
        batches[slot] = 0
    }

    fun wasUsed(slot: Int): Boolean = writes[slot] or reads[slot] != 0

    /** Whether [slot] was used since [batch] began. Batches are counted from 1. */
    fun isInBatch(slot: Int, batch: Long): Boolean = batches[slot] == batch

    /** The uses that have to end before [use] can start, 0 for a layout without content, or [NONE]. */
    fun barrierFor(slot: Int, use: Int): Int {
        val write = writes[slot]
        val read = reads[slot]
        return when {
            hasLayout -> if (use == read) NONE else read or write
            use and Use.WRITES == 0 -> if (read and use != 0 || write == 0) NONE else write
            // The reads waited for the write before them already.
            read != 0 -> read
            write != 0 -> write
            else -> NONE
        }
    }

    /** Remembers that [slot] is now used by [use]. */
    fun use(slot: Int, use: Int, batch: Long) {
        batches[slot] = batch
        if (use and Use.WRITES != 0) {
            writes[slot] = use
            reads[slot] = 0
        } else if (hasLayout) {
            writes[slot] = 0
            reads[slot] = use
        } else {
            reads[slot] = reads[slot] or use
        }
    }

    companion object {
        const val NONE: Int = -1
    }
}
