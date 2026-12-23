package dev.ruben.kfx.backend

import dev.ruben.kfx.BindGroupLayout
import dev.ruben.kfx.Blend
import dev.ruben.kfx.Filter
import dev.ruben.kfx.Format
import dev.ruben.kfx.RenderShader
import dev.ruben.kfx.WindowHandle

/** Only for implementing backends. It can change at any time. */
@RequiresOptIn
@Retention(AnnotationRetention.BINARY)
public annotation class KfxBackendApi

/** Opens the GPU with one graphics API. */
public interface BackendFactory {
    @KfxBackendApi
    public fun create(validation: Boolean): Backend
}

/**
 * One graphics API. Objects are numbers that the backend chooses, but never 0. The caller makes sure that an object is no
 * longer used when it's destroyed.
 *
 * Frames are counted from 1. Between [beginFrame] and [endFrame], [currentFrame] is the one being recorded.
 */
@KfxBackendApi
public interface Backend : AutoCloseable {
    /** How many frames can be worked on at the same time, by the CPU and the GPU together. */
    public val framesInFlight: Int
    public val currentFrame: Long

    /** The last frame that the GPU has finished. */
    public val completedFrame: Long

    /** How many messages the validation of the graphics API gave. */
    public val validationMessages: Int

    public fun createSurface(window: WindowHandle): BackendSurface

    public fun createBuffer(size: Long, memory: MemoryKind, name: String?): Long
    public fun destroyBuffer(buffer: Long)

    /** Where the CPU finds a buffer that isn't in [MemoryKind.Gpu]. */
    public fun mappedAddress(buffer: Long): Long

    public fun createTexture(width: Int, height: Int, format: Format, isTarget: Boolean, name: String?): Long
    public fun destroyTexture(texture: Long)
    public fun createSampler(filter: Filter): Long
    public fun destroySampler(sampler: Long)

    /** [resources] are in the order of the entries. The uniform data is in [uniforms], at an offset given for each use. */
    public fun createBindGroup(layout: BindGroupLayout, uniforms: Long, resources: LongArray): Long
    public fun destroyBindGroup(group: Long)

    public fun createRenderPipeline(shader: RenderShader, colorFormat: Format, blend: Blend?): Long
    public fun destroyRenderPipeline(pipeline: Long)

    /**
     * Waits until there is room for another frame. Returns `false` if nothing can be drawn to [surface], as in a minimized
     * window. Without one, the frame isn't shown.
     */
    public fun beginFrame(surface: BackendSurface?): Boolean

    public fun barriers(barriers: BarrierList)

    /** Runs [commands] that copy. */
    public fun copy(commands: CommandStream)

    /** Runs [commands] that draw to the texture [target], or to the surface of this frame if it is 0. */
    public fun renderPass(
        target: Long, clear: Boolean, red: Float, green: Float, blue: Float, alpha: Float, commands: CommandStream,
    )

    /** Submits the frame, and shows it if it has a surface. */
    public fun endFrame()

    public fun waitIdle()
}

@KfxBackendApi
public interface BackendSurface : AutoCloseable {
    public val format: Format
    public val width: Int
    public val height: Int
}

@KfxBackendApi
public enum class MemoryKind {
    /** Fast for the GPU, and out of reach for the CPU. */
    Gpu,

    /** The CPU writes it, and shaders read it. */
    Upload,

    /** The CPU writes it, and the GPU only copies from it. */
    Staging,

    /** The GPU writes it, and the CPU reads it. */
    Readback,
}
