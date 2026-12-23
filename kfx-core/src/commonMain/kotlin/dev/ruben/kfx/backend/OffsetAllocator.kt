package dev.ruben.kfx.backend

/**
 * Divides [size] units of memory. It only does the bookkeeping, so it works for any kind of memory.
 *
 * Free parts are in 240 lists by size, with 8 sizes for each power of two. A bit for each list tells whether it has
 * something. So taking and freeing both take the same short time, however much is in use. The idea is from Sebastian
 * Aaltonen's [OffsetAllocator](https://github.com/sebbbi/OffsetAllocator).
 */
@KfxBackendApi
public class OffsetAllocator(private val size: Int) {
    // A part is an index into these. Neighbors are next to each other in memory, and siblings are in the same list.
    private var offsets = IntArray(16)
    private var sizes = IntArray(16)
    private var isFree = BooleanArray(16)
    private var previousNeighbor = IntArray(16)
    private var nextNeighbor = IntArray(16)
    private var previousSibling = IntArray(16)
    private var nextSibling = IntArray(16)
    private var unusedParts = IntArray(16)
    private var unusedCount = 0
    private var partCount = 0

    private val lists = IntArray(LISTS) { NONE }
    private val nonEmptyLists = LongArray(LISTS / 64 + 1)

    /** The number of units that aren't taken. They may not be next to each other. */
    public var free: Int = size
        private set

    public val isEmpty: Boolean get() = free == size

    init {
        require(size > 0)
        addFree(newPart(0, size, NONE, NONE))
    }

    /** Takes [count] units. Returns the part, for [offset] and [release], or [NONE] if there is no room. */
    public fun allocate(count: Int): Int {
        require(count > 0)
        val list = firstNonEmpty(listFor(count, roundUp = true))
        if (list == NONE) return NONE
        val part = lists[list]
        removeFree(part)
        val rest = sizes[part] - count
        if (rest > 0) {
            sizes[part] = count
            val next = nextNeighbor[part]
            val remainder = newPart(offsets[part] + count, rest, part, next)
            nextNeighbor[part] = remainder
            if (next != NONE) previousNeighbor[next] = remainder
            addFree(remainder)
        }
        free -= count
        return part
    }

    public fun offset(part: Int): Int = offsets[part]

    public fun release(part: Int) {
        check(!isFree[part]) { "This memory is free already" }
        free += sizes[part]
        val previous = previousNeighbor[part]
        if (previous != NONE && isFree[previous]) {
            removeFree(previous)
            offsets[part] = offsets[previous]
            absorb(part, previous, previousNeighbor[previous], nextNeighbor[part])
        }
        val next = nextNeighbor[part]
        if (next != NONE && isFree[next]) {
            removeFree(next)
            absorb(part, next, previousNeighbor[part], nextNeighbor[next])
        }
        addFree(part)
    }

    /** Makes [other] a part of [part], which is then between [previous] and [next]. */
    private fun absorb(part: Int, other: Int, previous: Int, next: Int) {
        sizes[part] += sizes[other]
        previousNeighbor[part] = previous
        nextNeighbor[part] = next
        if (previous != NONE) nextNeighbor[previous] = part
        if (next != NONE) previousNeighbor[next] = part
        // It's no longer anywhere, so nothing may take it for memory that can be released.
        isFree[other] = true
        unusedParts[unusedCount++] = other
    }

    private fun newPart(offset: Int, size: Int, previous: Int, next: Int): Int {
        val part = if (unusedCount > 0) unusedParts[--unusedCount] else partCount++
        if (part == offsets.size) grow()
        offsets[part] = offset
        sizes[part] = size
        previousNeighbor[part] = previous
        nextNeighbor[part] = next
        return part
    }

    private fun grow() {
        val capacity = offsets.size * 2
        offsets = offsets.copyOf(capacity)
        sizes = sizes.copyOf(capacity)
        isFree = isFree.copyOf(capacity)
        previousNeighbor = previousNeighbor.copyOf(capacity)
        nextNeighbor = nextNeighbor.copyOf(capacity)
        previousSibling = previousSibling.copyOf(capacity)
        nextSibling = nextSibling.copyOf(capacity)
        unusedParts = unusedParts.copyOf(capacity)
    }

    private fun addFree(part: Int) {
        val list = listFor(sizes[part], roundUp = false)
        val first = lists[list]
        isFree[part] = true
        previousSibling[part] = NONE
        nextSibling[part] = first
        if (first != NONE) previousSibling[first] = part
        lists[list] = part
        nonEmptyLists[list / 64] = nonEmptyLists[list / 64] or (1L shl list % 64)
    }

    private fun removeFree(part: Int) {
        val previous = previousSibling[part]
        val next = nextSibling[part]
        isFree[part] = false
        if (next != NONE) previousSibling[next] = previous
        if (previous != NONE) {
            nextSibling[previous] = next
        } else {
            val list = listFor(sizes[part], roundUp = false)
            lists[list] = next
            if (next == NONE) nonEmptyLists[list / 64] = nonEmptyLists[list / 64] and (1L shl list % 64).inv()
        }
    }

    private fun firstNonEmpty(from: Int): Int {
        var word = from / 64
        var bits = nonEmptyLists[word] and (-1L shl from % 64)
        while (bits == 0L) {
            if (++word == nonEmptyLists.size) return NONE
            bits = nonEmptyLists[word]
        }
        return word * 64 + bits.countTrailingZeroBits()
    }

    public companion object {
        public const val NONE: Int = -1
        private const val LISTS = 240

        /**
         * The list for a size. Everything in a list is at least as large as the size that starts it. So free parts are
         * rounded down, and what is searched for is rounded up, which means that the first part found always fits.
         */
        private fun listFor(size: Int, roundUp: Boolean): Int {
            if (size < 8) return size
            val shift = 28 - size.countLeadingZeroBits()
            val list = (shift + 1) * 8 + (size ushr shift and 7)
            return if (roundUp && size and ((1 shl shift) - 1) != 0) list + 1 else list
        }
    }
}
