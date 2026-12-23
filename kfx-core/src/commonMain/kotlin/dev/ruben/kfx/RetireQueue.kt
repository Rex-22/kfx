package dev.ruben.kfx

/** Native objects that can be destroyed once the GPU has finished the frame that may still use them. */
internal class RetireQueue {
    // A ring of pairs: the object, and the frame.
    private var entries = LongArray(16)
    private var first = 0
    private var count = 0

    /** Adds [native], to be destroyed after [frame]. Frames can't go back. */
    fun retire(native: Long, frame: Long) {
        val capacity = entries.size / 2
        if (count == capacity) {
            val old = entries
            entries = LongArray(old.size * 2)
            for (i in old.indices) entries[i] = old[(first * 2 + i) % old.size]
            first = 0
        }
        val slot = (first + count++) % (entries.size / 2) * 2
        entries[slot] = native
        entries[slot + 1] = frame
    }

    /** Takes everything that isn't used after [completedFrame]. */
    inline fun drain(completedFrame: Long, destroy: (Long) -> Unit) {
        while (count > 0 && entries[first * 2 + 1] <= completedFrame) {
            val native = entries[first * 2]
            first = (first + 1) % (entries.size / 2)
            count--
            destroy(native)
        }
    }
}
