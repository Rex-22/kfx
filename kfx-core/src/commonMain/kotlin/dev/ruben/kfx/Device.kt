package dev.ruben.kfx

import dev.ruben.kfx.backend.Backend
import dev.ruben.kfx.backend.BackendFactory
import dev.ruben.kfx.backend.BackendSurface
import dev.ruben.kfx.backend.CommandStream

/**
 * A GPU. Use it from one thread.
 *
 * With [validation], the graphics API checks how it is used and prints what is wrong. That is slow, and needs its
 * developer tools to be installed.
 */
public class Device(factory: BackendFactory, validation: Boolean = false) : AutoCloseable {
    private val backend: Backend = factory.create(validation)
    private val pipelines = HandlePool("pipeline")
    private var nativePipelines = LongArray(pipelines.capacity)
    private val retired = RetireQueue()
    private val surfaces = mutableListOf<Surface>()
    private val frame = Frame(this)
    private var isInFrame = false

    /** How many messages the validation gave. */
    public val validationMessages: Int get() = backend.validationMessages

    /** Makes it possible to draw to [window]. Close it before the window. */
    public fun surface(window: WindowHandle): Surface = Surface(this, backend.createSurface(window)).also { surfaces += it }

    public fun renderPipeline(shader: RenderShader, color: Format): RenderPipeline {
        val native = backend.createRenderPipeline(shader, color)
        val handle = pipelines.allocate()
        if (nativePipelines.size < pipelines.capacity) nativePipelines = nativePipelines.copyOf(pipelines.capacity)
        nativePipelines[pipelines.index(handle)] = native
        return RenderPipeline(handle)
    }

    /** Destroys [pipeline] once the GPU doesn't use it anymore. */
    public fun destroy(pipeline: RenderPipeline) {
        val native = native(pipeline)
        pipelines.free(pipeline.handle)
        retired.retire(native, backend.currentFrame)
    }

    internal fun native(pipeline: RenderPipeline): Long = nativePipelines[pipelines.index(pipeline.handle)]

    /**
     * Draws one frame to [surface] and shows it. Waits if the GPU is too far behind. Returns `false` without calling
     * [draw] if there is nothing to draw to, as in a minimized window.
     */
    public inline fun frame(surface: Surface, draw: Frame.(target: Surface) -> Unit): Boolean {
        val frame = beginFrame(surface) ?: return false
        try {
            frame.draw(surface)
        } finally {
            endFrame()
        }
        return true
    }

    @PublishedApi
    internal fun beginFrame(surface: Surface): Frame? {
        check(!isInFrame) { "A frame can't be drawn inside of another one" }
        check(surface in surfaces) { "The surface was closed, or belongs to another device" }
        if (!backend.beginFrame(surface.backend)) return null
        isInFrame = true
        retired.drain(backend.completedFrame, backend::destroyRenderPipeline)
        frame.begin(surface)
        return frame
    }

    @PublishedApi
    internal fun endFrame() {
        isInFrame = false
        backend.endFrame()
    }

    internal fun renderPass(clear: Color?, commands: CommandStream) {
        val color = clear ?: Color.Black
        backend.renderPass(clear != null, color.red, color.green, color.blue, color.alpha, commands)
    }

    internal fun close(surface: Surface) {
        if (!surfaces.remove(surface)) return
        backend.waitIdle()
        surface.backend.close()
    }

    /** Waits for the GPU, and destroys everything that belongs to this. */
    override fun close() {
        backend.waitIdle()
        for (surface in surfaces.toList()) close(surface)
        retired.drain(Long.MAX_VALUE, backend::destroyRenderPipeline)
        pipelines.forEachIndex { backend.destroyRenderPipeline(nativePipelines[it]) }
        backend.close()
    }
}

/** The part of a window that a [Device] draws to. */
public class Surface internal constructor(private val device: Device, internal val backend: BackendSurface) : AutoCloseable {
    public val format: Format get() = backend.format
    public val width: Int get() = backend.width
    public val height: Int get() = backend.height

    override fun close(): Unit = device.close(this)
}

/** A frame that is being drawn, see [Device.frame]. */
public class Frame internal constructor(private val device: Device) {
    private val pass = RenderPass(device)
    private lateinit var surface: Surface
    private var hasContent = false

    internal fun begin(surface: Surface) {
        this.surface = surface
        pass.isOpen = false
        hasContent = false
    }

    /**
     * Draws to [color]. It keeps what was drawn before, unless there is a color to [clear] it with. The first pass of a
     * frame has to clear, because a window doesn't keep its previous frame.
     */
    public inline fun render(color: Surface, clear: Color? = null, draw: RenderPass.() -> Unit) {
        beginPass(color, clear).draw()
        endPass(clear)
    }

    @PublishedApi
    internal fun beginPass(color: Surface, clear: Color?): RenderPass {
        check(!pass.isOpen) { "A pass can't be inside of another one" }
        check(color === surface) { "This frame is for another surface" }
        check(clear != null || hasContent) { "The first pass of a frame has to clear" }
        hasContent = true
        pass.begin()
        return pass
    }

    @PublishedApi
    internal fun endPass(clear: Color?) {
        pass.isOpen = false
        device.renderPass(clear, pass.commands)
    }
}

/** The commands of a pass, see [Frame.render]. */
public class RenderPass internal constructor(private val device: Device) {
    internal val commands = CommandStream()
    internal var isOpen = false
    private var hasPipeline = false

    internal fun begin() {
        commands.clear()
        isOpen = true
        hasPipeline = false
    }

    /** Uses [pipeline] for what is drawn next. */
    public fun pipeline(pipeline: RenderPipeline) {
        checkOpen()
        commands.setPipeline(device.native(pipeline))
        hasPipeline = true
    }

    public fun draw(vertices: Int, instances: Int = 1, firstVertex: Int = 0, firstInstance: Int = 0) {
        checkOpen()
        check(hasPipeline) { "Set a pipeline before drawing" }
        commands.draw(vertices, instances, firstVertex, firstInstance)
    }

    private fun checkOpen() = check(isOpen) { "This pass has ended" }
}
