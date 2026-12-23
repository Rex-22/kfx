package dev.ruben.kfx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class HandlePoolTest {
    private val pool = HandlePool("thing")

    @Test fun finds_every_handle_after_growing() {
        val handles = List(100) { pool.allocate() }
        assertEquals((0 until 100).toList(), handles.map(pool::index))
        assertEquals(100, pool.count)
    }

    @Test fun rejects_freed_handles_when_the_slot_is_used_again() {
        val old = pool.allocate()
        pool.free(old)
        assertFailsWith<IllegalStateException> { pool.index(old) }
        val new = pool.allocate()
        assertEquals(0, pool.index(new))
        assertNotEquals(old, new)
        assertFailsWith<IllegalStateException> { pool.index(old) }
        assertFailsWith<IllegalStateException> { pool.free(old) }
    }

    @Test fun rejects_handles_it_never_gave() {
        assertFailsWith<IllegalStateException> { pool.index(0) }
        assertFailsWith<IllegalStateException> { pool.index(1L shl 32 or 5) }
    }

    @Test fun visits_only_slots_in_use() {
        val handles = List(3) { pool.allocate() }
        pool.free(handles[1])
        val seen = mutableListOf<Int>()
        pool.forEachIndex { seen += it }
        assertEquals(listOf(0, 2), seen)
    }
}
