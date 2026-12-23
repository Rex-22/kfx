package dev.ruben.kfx

import dev.ruben.kfx.backend.OffsetAllocator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class OffsetAllocatorTest {
    @Test fun never_gives_memory_twice() {
        val size = 1 shl 16
        val allocator = OffsetAllocator(size)
        val owner = IntArray(size)
        val parts = mutableListOf<Pair<Int, Int>>()
        val random = Random(1)
        var refused = 0
        repeat(20_000) {
            if (random.nextInt(5) < 3) {
                val count = 1 + random.nextInt(1 shl random.nextInt(1, 12))
                val part = allocator.allocate(count)
                if (part == OffsetAllocator.NONE) { refused++; return@repeat }
                val start = allocator.offset(part)
                replace(owner, start, count, 0, part + 1)
                parts += part to count
            } else if (parts.isNotEmpty()) {
                val (part, count) = parts.removeAt(random.nextInt(parts.size))
                val start = allocator.offset(part)
                replace(owner, start, count, part + 1, 0)
                allocator.release(part)
            }
            assertEquals(size - parts.sumOf { it.second }, allocator.free)
        }
        assertTrue(refused > 0, "The test never ran out of memory")
        for ((part, _) in parts) allocator.release(part)
        // Everything is one part again.
        assertNotEquals(OffsetAllocator.NONE, allocator.allocate(size))
    }

    private fun replace(owner: IntArray, start: Int, count: Int, old: Int, new: Int) {
        // A call to assertEquals for each would take most of a minute.
        for (i in start until start + count) {
            if (owner[i] != old) fail("$i belongs to ${owner[i]}, not $old")
            owner[i] = new
        }
    }

    @Test fun refuses_what_does_not_fit() {
        val allocator = OffsetAllocator(100)
        val part = allocator.allocate(60)
        assertEquals(OffsetAllocator.NONE, allocator.allocate(41))
        allocator.release(part)
        assertFailsWith<IllegalStateException> { allocator.release(part) }
        assertTrue(allocator.isEmpty)
    }
}
