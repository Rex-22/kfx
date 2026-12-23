package dev.ruben.kfx

import dev.ruben.kfx.backend.*

/** Writes down what it is asked to do. A frame is only done when a test says so. */
class FakeBackend : Backend, BackendFactory {
    val log = mutableListOf<String>()
    val live = mutableSetOf<Long>()
    private var last = 0L

    override fun create(validation: Boolean) = this
    override val framesInFlight = 2
    override var currentFrame = 0L
    override var completedFrame = 0L
    override val validationMessages = 0

    private fun make() = (++last).also { live += it }
    private fun destroy(native: Long) = check(live.remove(native)) { "$native was destroyed twice" }

    override fun createSurface(window: WindowHandle) = error("There are no windows")
    override fun createBuffer(size: Long, memory: MemoryKind, name: String?) = make()
    override fun destroyBuffer(buffer: Long) = destroy(buffer)
    override fun mappedAddress(buffer: Long) = buffer * 1_000_000_000
    override fun createTexture(width: Int, height: Int, format: Format, isTarget: Boolean, name: String?) = make()
    override fun destroyTexture(texture: Long) = destroy(texture)
    override fun createSampler(filter: Filter) = make()
    override fun destroySampler(sampler: Long) = destroy(sampler)
    override fun createBindGroup(layout: BindGroupLayout, uniforms: Long, resources: LongArray) = make()
    override fun destroyBindGroup(group: Long) = destroy(group)
    override fun createRenderPipeline(shader: RenderShader, colorFormat: Format, blend: Blend?) = make()
    override fun destroyRenderPipeline(pipeline: Long) = destroy(pipeline)

    override fun beginFrame(surface: BackendSurface?): Boolean {
        currentFrame++
        completedFrame = maxOf(completedFrame, currentFrame - framesInFlight)
        return true
    }

    override fun barriers(barriers: BarrierList) {
        log += (0 until barriers.size).joinToString(prefix = "barriers ") { "${barriers.from(it)}>${barriers.to(it)}" }
    }

    override fun copy(commands: CommandStream) {
        // Every copy of these tests is one from buffer to buffer.
        log += "copy ${commands.size / 6}"
    }

    override fun renderPass(
        target: Long, clear: Boolean, red: Float, green: Float, blue: Float, alpha: Float, commands: CommandStream,
    ) {
        log += "pass"
    }

    override fun endFrame() {}
    override fun waitIdle() {
        completedFrame = currentFrame
    }

    override fun close() {}
}
