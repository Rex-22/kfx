package dev.ruben.kfx.vulkan

import dev.ruben.kfx.*
import shaders.SpriteShader
import kotlin.test.Test
import kotlin.test.assertEquals

/** Draws without a window, and looks at the pixels. Needs a GPU, and the Vulkan SDK for the validation. */
class VulkanSpritesTest {
    private val red = 0xFF0000FFu
    private val green = 0x00FF00FFu
    private val blue = 0x0000FFFFu
    private val white = 0xFFFFFFFFu
    private val black = 0x000000FFu

    private fun ByteArray.pixel(x: Int, y: Int): UInt {
        val at = (y * SIZE + x) * 4
        return (0 until 4).fold(0u) { result, i -> result shl 8 or this[at + i].toUByte().toUInt() }
    }

    private fun bytes(vararg pixels: UInt) =
        ByteArray(pixels.size * 4) { (pixels[it / 4] shr (24 - it % 4 * 8)).toByte() }

    @Test fun draws_sprites_that_change_every_frame() {
        val device = Device(VulkanBackend, validation = true)
        val target = device.texture(SIZE, SIZE, Format.Rgba8Unorm, isTarget = true, name = "target")
        val atlas = device.texture(2, 2, Format.Rgba8Unorm, name = "atlas")
        val sprites = device.buffer(2L * SpriteShader.Sprite.SIZE, "sprites")
        val pipeline = device.renderPipeline(SpriteShader, Format.Rgba8Unorm, Blend.Alpha)
        val scene = SpriteShader.scene(device, sprites, atlas, device.sampler(Filter.Nearest))
        // From pixels, with the origin at the bottom left, to -1..1.
        val scale = 2f / SIZE
        val projection = floatArrayOf(scale, 0f, 0f, 0f, 0f, scale, 0f, 0f, 0f, 0f, 1f, 0f, -1f, -1f, 0f, 1f)

        fun draw(offset: Float, alpha: Float) {
            device.frame {
                write(sprites, 2L * SpriteShader.Sprite.SIZE) { memory ->
                    val writer = SpriteShader.Sprite(memory)
                    writer[0].apply { position(0f, 0f); size(16f, 16f); color(1f, 1f, 1f, 1f) }
                    writer[1].apply { position(32f, 32f); size(16f, 16f); color(1f, 1f, 1f, alpha) }
                }
                render(target, clear = Color.Black) {
                    pipeline(pipeline)
                    bind(scene) { memory ->
                        SpriteShader.Scene(memory).camera.apply { viewProjection(projection); offset(offset, 0f) }
                    }
                    // Two draws, to see that instances are counted from the first one.
                    draw(vertices = 6, instances = 1)
                    draw(vertices = 6, instances = 1, firstInstance = 1)
                }
            }
        }

        device.frame { write(atlas, bytes(red, green, blue, white)) }
        draw(offset = 0f, alpha = 1f)
        val first = device.read(target)
        // The sprite at the bottom left. Pixels are counted from the top.
        assertEquals(listOf(red, green), listOf(first.pixel(4, SIZE - 12), first.pixel(12, SIZE - 12)))
        assertEquals(listOf(blue, white), listOf(first.pixel(4, SIZE - 4), first.pixel(12, SIZE - 4)))
        assertEquals(red, first.pixel(36, SIZE - 44))
        assertEquals(black, first.pixel(20, SIZE - 4))

        // More frames than the CPU and GPU share, so all memory is used again.
        repeat(5) { draw(offset = 8f, alpha = 0.2f) }
        val second = device.read(target)
        assertEquals(black, second.pixel(4, SIZE - 12))
        assertEquals(red, second.pixel(12, SIZE - 12))
        assertEquals(0x330000FFu, second.pixel(44, SIZE - 44))

        device.close()
        assertEquals(0, device.validationMessages)
    }

    private companion object {
        const val SIZE = 64
    }
}
