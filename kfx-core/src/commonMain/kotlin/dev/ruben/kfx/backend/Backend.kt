package dev.ruben.kfx.backend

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
 * One graphics API. Objects are native pointers as numbers.
 *
 * Frames are counted from 1. Between [beginFrame] and [endFrame], [currentFrame] is the one being recorded.
 */
@KfxBackendApi
public interface Backend : AutoCloseable {
    public val currentFrame: Long

    /** The last frame that the GPU has finished. */
    public val completedFrame: Long

    /** How many messages the validation of the graphics API gave. */
    public val validationMessages: Int

    public fun createSurface(window: WindowHandle): BackendSurface
    public fun createRenderPipeline(shader: RenderShader, colorFormat: Format): Long
    public fun destroyRenderPipeline(pipeline: Long)

    /** Waits until there is room for another frame. Returns `false` if nothing can be drawn, as in a minimized window. */
    public fun beginFrame(surface: BackendSurface): Boolean

    /** Runs the recorded [commands] in a pass that draws to the surface of this frame. */
    public fun renderPass(clear: Boolean, red: Float, green: Float, blue: Float, alpha: Float, commands: CommandStream)

    /** Submits the frame and shows it. */
    public fun endFrame()

    public fun waitIdle()
}

@KfxBackendApi
public interface BackendSurface : AutoCloseable {
    public val format: Format
    public val width: Int
    public val height: Int
}
