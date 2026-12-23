package dev.ruben.kfx

import dev.ruben.kfx.backend.MemoryKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DeviceTest {
    private val backend = FakeBackend()
    private val device = Device(backend, uniformBytesPerFrame = 512)

    private val layout = BindGroupLayout(
        "group", 0, uniformSize = 16,
        listOf(
            BindGroupEntry("data", ResourceKind.StorageBuffer, 1), BindGroupEntry("image", ResourceKind.Texture, 2),
        ),
    )
    private val shader = object : RenderShader("shader", "v", "f", listOf(layout)) {
        override val spirv = ByteArray(0)
    }
    private val pipeline = device.renderPipeline(shader, Format.Rgba8Unorm)
    private val buffer = device.buffer(64, "data")
    private val image = device.texture(4, 4, Format.Rgba8Unorm, isTarget = true, name = "image")
    private val target = device.texture(4, 4, Format.Rgba8Unorm, isTarget = true, name = "target")
    private val group = device.bindGroup(layout, buffer, image)

    private fun RenderPass.drawGroup() {
        pipeline(pipeline)
        bind(group) {}
        draw(3)
    }

    @Test fun copies_that_do_not_depend_on_each_other_share_barriers() {
        val other = device.buffer(64)
        device.frame {
            write(buffer, 64) {}
            write(other, 64) {}
            write(buffer, 32) {}
        }
        assertEquals(listOf("copy 2", "barriers 2>2", "copy 1"), backend.log)
    }

    @Test fun passes_wait_for_what_they_read_before_they_begin() {
        device.frame {
            write(buffer, 64) {}
            render(image, clear = Color.Black) {}
            render(target, clear = Color.Black) { drawGroup(); drawGroup() }
        }
        assertEquals(listOf("copy 1", "barriers 0>8", "pass", "barriers 0>8, 2>4, 8>4", "pass"), backend.log)
    }

    @Test fun a_pass_cannot_read_its_own_target() {
        val error = assertFailsWith<IllegalStateException> {
            device.frame { render(image, clear = Color.Black) { drawGroup() } }
        }
        assertEquals("The texture \"image\" is used in two ways in the same pass", error.message)
    }

    @Test fun mistakes_are_errors() {
        fun fails(draw: RenderPass.() -> Unit) = assertFailsWith<IllegalStateException> {
            device.frame { render(target, clear = Color.Black, draw = draw) }
        }.message
        assertEquals("The texture \"image\" has no content", fails { drawGroup() })
        assertEquals("Set a pipeline and bind all of its groups before drawing", fails { pipeline(pipeline); draw(3) })
        device.frame { render(image, clear = Color.Black) {} }
        assertEquals("This frame binds more uniform data than fits in 0 KiB", fails { repeat(3) { drawGroup() } })
        device.destroy(buffer)
        assertEquals("This buffer was destroyed, or belongs to another device", fails { drawGroup() })
    }

    @Test fun resources_live_until_the_gpu_is_done_with_them() {
        val before = backend.live.size
        device.frame { write(buffer, 64) {} }
        val staging = 1
        device.destroy(buffer)
        device.frame {}
        assertEquals(before + staging, backend.live.size)
        device.frame {}
        assertEquals(before + staging - 1, backend.live.size)
        device.close()
        assertTrue(backend.live.isEmpty())
    }

    @Test fun uploads_of_two_frames_never_overlap() {
        val ring = UploadRing(backend, MemoryKind.Staging, 512, grows = true)
        val taken = mutableListOf<LongRange>()
        fun take(size: Long) = ring.take(size).address.let { taken += it until it + size }
        repeat(6) { frame ->
            backend.beginFrame(null)
            if (taken.size > 6) taken.clear()
            ring.beginFrame()
            take(100)
            // More than what fits, so it has to grow while the frame before is still in use.
            take(if (frame == 2) 5000 else 200)
            val last = taken.takeLast(4)
            for (a in last.indices) for (b in 0 until a) {
                assertTrue(last[a].last < last[b].first || last[b].last < last[a].first, "${last[a]} and ${last[b]}")
            }
        }
    }
}
