package dev.ruben.kfx

/**
 * Gives out handles for the slots of arrays. A handle has the index of its slot, and the generation: how often the slot
 * was taken or freed. So a handle that was freed is recognized, even if its slot is in use again.
 */
internal class HandlePool(private val what: String) {
    // Even: free. Odd: in use.
    private var generations = IntArray(8)
    private var free = IntArray(8)
    private var freeCount = 0
    private var size = 0

    /** The number of handles in use. */
    val count: Int get() = size - freeCount

    /** The number of slots that arrays next to this pool need. */
    val capacity: Int get() = generations.size

    fun allocate(): Long {
        val index = if (freeCount > 0) free[--freeCount] else size++
        if (index == generations.size) {
            generations = generations.copyOf(index * 2)
            free = free.copyOf(index * 2)
        }
        return (++generations[index]).toLong() shl 32 or index.toLong()
    }

    /** The slot of [handle]. Throws if it was freed. */
    fun index(handle: Long): Int {
        val index = handle.toInt()
        val generation = (handle ushr 32).toInt()
        check(index in 0 until size && generation and 1 == 1 && generations[index] == generation) {
            "This $what was destroyed, or belongs to another device"
        }
        return index
    }

    fun free(handle: Long) {
        val index = index(handle)
        generations[index]++
        free[freeCount++] = index
    }

    /** Calls [action] with every slot in use. */
    inline fun forEachIndex(action: (Int) -> Unit) {
        for (index in 0 until size) if (generations[index] and 1 == 1) action(index)
    }
}
