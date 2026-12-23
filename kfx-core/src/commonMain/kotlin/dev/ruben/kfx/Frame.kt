package dev.ruben.kfx

import dev.ruben.kfx.backend.CommandStream
import dev.ruben.kfx.backend.Use

/**
 * A frame that is being drawn, see [Device.frame]. The GPU does everything in the order in which it's called here, and
 * waits where one thing needs the result of another.
 */
public class Frame internal constructor(private val device: Device) {
    private val pass = RenderPass(device)
    private var surface: Surface? = null
    private var surfaceHasContent = false
    private var isOpen = false
    private var target = 0L

    internal fun begin(surface: Surface?) {
        this.surface = surface
        surfaceHasContent = false
        isOpen = true
        pass.isOpen = false
    }

    internal fun end() {
        isOpen = false
        pass.isOpen = false
    }

    /** Writes [size] bytes to [buffer], from [offset] on. All of them have to be written. */
    public inline fun write(buffer: Buffer, size: Long, offset: Long = 0, write: (UploadMemory) -> Unit) {
        write(beginWrite(buffer, offset, size))
    }

    @PublishedApi
    internal fun beginWrite(buffer: Buffer, offset: Long, size: Long): UploadMemory {
        checkOutsideOfPass()
        return device.recorder.writeBuffer(buffer, offset, size)
    }

    /** Replaces all of [texture] by [pixels], row by row from the top. */
    public fun write(texture: Texture, pixels: ByteArray) {
        checkOutsideOfPass()
        val info = device.textureInfos[device.textures.index(texture.handle)]!!
        val size = info.width * info.height * info.format.bytesPerPixel
        require(pixels.size == size) { "The texture needs $size bytes, not ${pixels.size}" }
        device.recorder.writeTexture(texture).put(0, pixels)
    }

    /**
     * Draws to [color]. It keeps what was drawn before, unless there is a color to [clear] it with. The first pass of a
     * frame has to clear, because a window doesn't keep its previous frame.
     */
    public inline fun render(color: Surface, clear: Color? = null, draw: RenderPass.() -> Unit) {
        beginPass(color, clear).draw()
        endPass(clear)
    }

    /** Draws to [color]. It keeps what was there before, unless there is a color to [clear] it with. */
    public inline fun render(color: Texture, clear: Color? = null, draw: RenderPass.() -> Unit) {
        beginPass(color, clear).draw()
        endPass(clear)
    }

    @PublishedApi
    internal fun beginPass(color: Surface, clear: Color?): RenderPass {
        checkOutsideOfPass()
        check(color === surface) { "This frame is for another surface" }
        check(clear != null || surfaceHasContent) { "The first pass of a frame has to clear" }
        surfaceHasContent = true
        device.recorder.beginPass()
        target = 0
        pass.begin(color.format)
        return pass
    }

    @PublishedApi
    internal fun beginPass(color: Texture, clear: Color?): RenderPass {
        checkOutsideOfPass()
        val index = device.textures.index(color.handle)
        val info = device.textureInfos[index]!!
        check(info.isTarget) { "${device.textures.describe(index)} wasn't made as a target" }
        check(clear != null || device.recorder.textureUses.wasUsed(index)) {
            "${device.textures.describe(index)} has no content, so the pass has to clear it"
        }
        device.recorder.beginPass()
        device.recorder.useTexture(index, Use.COLOR_TARGET)
        target = device.textures.native(index)
        pass.begin(info.format)
        return pass
    }

    @PublishedApi
    internal fun endPass(clear: Color?) {
        pass.isOpen = false
        device.recorder.endPass()
        val color = clear ?: Color.Black
        device.backend.renderPass(
            target, clear != null, color.red, color.green, color.blue, color.alpha, pass.commands,
        )
    }

    private fun checkOutsideOfPass() {
        check(isOpen) { "This frame has ended" }
        check(!pass.isOpen) { "This isn't possible inside of a pass" }
    }
}

/** The commands of a pass, see [Frame.render]. */
public class RenderPass internal constructor(private val device: Device) {
    internal val commands = CommandStream()
    internal var isOpen = false
    private var format = Format.Bgra8UnormSrgb
    private var pipeline: PipelineInfo? = null
    private val bound = arrayOfNulls<BindGroupLayout>(MAX_GROUPS)
    private var isReady = false

    internal fun begin(format: Format) {
        commands.clear()
        this.format = format
        isOpen = true
        isReady = false
        pipeline = null
        bound.fill(null)
    }

    /** Uses [pipeline] for what is drawn next. Bind groups stay if it has the same ones, up to the first that differs. */
    public fun pipeline(pipeline: RenderPipeline) {
        checkOpen()
        val index = device.pipelines.index(pipeline.handle)
        val info = device.pipelineInfos[index]!!
        check(info.colorFormat == format) {
            "${device.pipelines.describe(index)} draws to ${info.colorFormat}, but this pass to $format"
        }
        commands.setPipeline(device.pipelines.native(index))
        this.pipeline = info
        var same = 0
        while (same < info.groups.size && info.groups[same] === bound[same]) same++
        for (i in same until MAX_GROUPS) bound[i] = null
        isReady = same == info.groups.size
    }

    /** Uses [group], which has no uniform data, for what is drawn next. Set the pipeline first. */
    public fun bind(group: BindGroup) {
        val index = beginBind(group)
        val layout = device.groupInfos[index]!!.layout
        check(layout.uniformSize == 0) { "${layout.name} needs uniform data" }
        commands.setBindGroup(layout.index, device.groups.native(index), 0)
    }

    /** Uses [group] for what is drawn next, with the uniform data that [write] writes. Set the pipeline first. */
    public inline fun bind(group: BindGroup, write: (UploadMemory) -> Unit) {
        write(bindWithUniforms(group))
    }

    @PublishedApi
    internal fun bindWithUniforms(group: BindGroup): UploadMemory {
        val index = beginBind(group)
        val layout = device.groupInfos[index]!!.layout
        check(layout.uniformSize > 0) { "${layout.name} has no uniform data" }
        val memory = device.uniforms.take(layout.uniformSize.toLong())
        commands.setBindGroup(layout.index, device.groups.native(index), device.uniforms.offset)
        return memory
    }

    /** Checks [group] and notes how its resources are used. Returns its slot. */
    private fun beginBind(group: BindGroup): Int {
        checkOpen()
        val index = device.groups.index(group.handle)
        val info = device.groupInfos[index]!!
        val layout = info.layout
        val pipeline = checkNotNull(pipeline) { "Set the pipeline before binding" }
        check(layout.index < pipeline.groups.size && pipeline.groups[layout.index] === layout) {
            "The pipeline has no group ${layout.name}"
        }
        for (i in info.resources.indices) {
            val handle = info.resources[i]
            when (layout.entries[i].kind) {
                ResourceKind.StorageBuffer -> device.recorder.useBuffer(device.buffers.index(handle), Use.SHADER_READ)
                ResourceKind.Texture -> {
                    val texture = device.textures.index(handle)
                    check(device.recorder.textureUses.wasUsed(texture)) {
                        "${device.textures.describe(texture)} has no content"
                    }
                    device.recorder.useTexture(texture, Use.SHADER_READ)
                }
                ResourceKind.Sampler -> device.samplers.index(handle)
            }
        }
        bound[layout.index] = layout
        var ready = true
        for (i in pipeline.groups.indices) if (bound[i] == null) ready = false
        isReady = ready
        return index
    }

    public fun draw(vertices: Int, instances: Int = 1, firstVertex: Int = 0, firstInstance: Int = 0) {
        checkOpen()
        check(isReady) { "Set a pipeline and bind all of its groups before drawing" }
        commands.draw(vertices, instances, firstVertex, firstInstance)
    }

    private fun checkOpen() = check(isOpen) { "This pass has ended" }

    private companion object {
        /** What every graphics API has. */
        const val MAX_GROUPS = 4
    }
}
