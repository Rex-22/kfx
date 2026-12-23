package dev.ruben.kfx

import kotlin.test.Test
import kotlin.test.assertEquals

class RetireQueueTest {
    private val queue = RetireQueue()

    private fun drain(frame: Long) = buildList { queue.drain(frame) { add(it) } }

    @Test fun keeps_objects_until_their_frame_is_done() {
        queue.retire(10, 1)
        queue.retire(11, 1)
        queue.retire(20, 2)
        assertEquals(emptyList(), drain(0))
        assertEquals(listOf(10L, 11L), drain(1))
        assertEquals(listOf(20L), drain(5))
        assertEquals(emptyList(), drain(5))
    }

    @Test fun keeps_the_order_when_it_wraps_around_and_grows() {
        for (i in 1L..5) queue.retire(i, i)
        assertEquals((1L..5).toList(), drain(5))
        for (i in 6L..40) queue.retire(i, i)
        assertEquals((6L..20).toList(), drain(20))
        assertEquals((21L..40).toList(), drain(40))
    }
}
