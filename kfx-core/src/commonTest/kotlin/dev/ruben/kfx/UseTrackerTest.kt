package dev.ruben.kfx

import dev.ruben.kfx.backend.Use
import kotlin.test.Test
import kotlin.test.assertEquals

class UseTrackerTest {
    /** What each of [uses] has to wait for, when they follow each other. */
    private fun barriers(hasLayout: Boolean, vararg uses: Int): List<Int> {
        val tracker = UseTracker(hasLayout)
        tracker.reset(20)
        return uses.map { use -> tracker.barrierFor(20, use).also { tracker.use(20, use, 1) } }
    }

    private val none = UseTracker.NONE

    @Test fun buffers_wait_for_writes_and_before_writes() {
        assertEquals(
            listOf(none, Use.COPY_DESTINATION, none, Use.SHADER_READ, Use.COPY_DESTINATION),
            barriers(false, Use.COPY_DESTINATION, Use.SHADER_READ, Use.SHADER_READ, Use.COPY_DESTINATION, Use.COPY_DESTINATION),
        )
    }

    @Test fun every_kind_of_reading_a_buffer_waits_for_the_write() {
        assertEquals(
            listOf(none, Use.COPY_DESTINATION, Use.COPY_DESTINATION, none, Use.SHADER_READ or Use.COPY_SOURCE),
            barriers(false, Use.COPY_DESTINATION, Use.SHADER_READ, Use.COPY_SOURCE, Use.SHADER_READ, Use.COPY_DESTINATION),
        )
    }

    @Test fun textures_change_their_layout_for_each_use() {
        assertEquals(
            listOf(0, Use.COLOR_TARGET, Use.COLOR_TARGET, none, Use.SHADER_READ, Use.COPY_SOURCE),
            barriers(
                true, Use.COLOR_TARGET, Use.COLOR_TARGET, Use.SHADER_READ, Use.SHADER_READ, Use.COPY_SOURCE,
                Use.COLOR_TARGET,
            ),
        )
    }
}
