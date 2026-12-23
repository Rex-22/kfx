package dev.ruben.kfx

import dev.ruben.kfx.backend.Backend
import dev.ruben.kfx.backend.BackendFactory
import dev.ruben.kfx.backend.MemoryKind
import dev.ruben.kfx.backend.Use

/**
 * A GPU. Use it from one thread.
 *
 * Resources stay until they are destroyed, or the device is closed. Destroying one is always safe: the GPU finishes with
 * it first.
 *
 * With [validation], the graphics API checks how it is used and prints what is wrong. That is slow, and needs its
 * developer tools to be installed. One frame can bind [uniformBytesPerFrame] of uniform data.
 */
public class Device(
    factory: BackendFactory,
    validation: Boolean = false,
    uniformBytesPerFrame: Int = 1024 * 1024,
) : AutoCloseable {
    internal val backend: Backend = factory.create(validation)
    internal val buffers = ResourcePool("buffer", backend::destroyBuffer)
    internal val textures = ResourcePool("texture", backend::destroyTexture)
    internal val samplers = ResourcePool("sampler", backend::destroySampler)
    internal val groups = ResourcePool("bind group", backend::destroyBindGroup)
    internal val pipelines = ResourcePool("pipeline", backend::destroyRenderPipeline)

    // What is known about the resource in each slot of the pools.
    internal var bufferSizes = LongArray(0)
    internal var textureInfos = arrayOfNulls<TextureInfo>(0)
    internal var groupInfos = arrayOfNulls<GroupInfo>(0)
    internal var pipelineInfos = arrayOfNulls<PipelineInfo>(0)

    internal val uniforms = UploadRing(backend, MemoryKind.Upload, uniformBytesPerFrame.toLong(), grows = false)
    internal val recorder = Recorder(this)
    private val surfaces = mutableListOf<Surface>()
    private val frame = Frame(this)
    private var isInFrame = false

    /** How many messages the validation gave. */
    public val validationMessages: Int get() = backend.validationMessages

    /** Makes it possible to draw to [window]. Close it before the window. */
    public fun surface(window: WindowHandle): Surface = Surface(this, backend.createSurface(window)).also { surfaces += it }

    /** Makes a buffer of [size] bytes. What is in it at first is unknown. The [name] is for messages. */
    public fun buffer(size: Long, name: String? = null): Buffer = buffer(size, MemoryKind.Gpu, name)

    private fun buffer(size: Long, memory: MemoryKind, name: String?): Buffer {
        require(size > 0) { "A buffer can't have $size bytes" }
        val handle = buffers.add(backend.createBuffer(size, memory, name), name)
        val index = buffers.index(handle)
        bufferSizes = bufferSizes.copyOf(buffers.capacity)
        bufferSizes[index] = size
        recorder.bufferUses.reset(index)
        return Buffer(handle)
    }

    /** Makes a texture without content. Only if it [isTarget], passes can draw to it. The [name] is for messages. */
    public fun texture(
        width: Int, height: Int, format: Format, isTarget: Boolean = false, name: String? = null,
    ): Texture {
        require(width > 0 && height > 0) { "A texture can't have the size $width x $height" }
        val handle = textures.add(backend.createTexture(width, height, format, isTarget, name), name)
        val index = textures.index(handle)
        textureInfos = textureInfos.copyOf(textures.capacity)
        textureInfos[index] = TextureInfo(width, height, format, isTarget)
        recorder.textureUses.reset(index)
        return Texture(handle)
    }

    public fun sampler(filter: Filter = Filter.Linear): Sampler = Sampler(samplers.add(backend.createSampler(filter), null))

    /**
     * Puts together the [resources] for the entries of [layout], in the same order. The generated shaders have a function
     * with names and types for this. It can't be used anymore once one of its resources is destroyed.
     */
    public fun bindGroup(layout: BindGroupLayout, vararg resources: Resource): BindGroup {
        require(resources.size == layout.entries.size) {
            "${layout.name} has ${layout.entries.size} resources, not ${resources.size}"
        }
        val handles = LongArray(resources.size)
        val natives = LongArray(resources.size)
        layout.entries.forEachIndexed { i, entry ->
            val resource = resources[i]
            val (kind, pool, handle) = when (resource) {
                is Buffer -> Triple(ResourceKind.StorageBuffer, buffers, resource.handle)
                is Texture -> Triple(ResourceKind.Texture, textures, resource.handle)
                is Sampler -> Triple(ResourceKind.Sampler, samplers, resource.handle)
            }
            require(kind == entry.kind) { "${layout.name}.${entry.name} is a ${entry.kind}, not a $kind" }
            handles[i] = handle
            natives[i] = pool.native(pool.index(handle))
        }
        val handle = groups.add(backend.createBindGroup(layout, uniforms.buffer, natives), layout.name)
        groupInfos = groupInfos.copyOf(groups.capacity)
        groupInfos[groups.index(handle)] = GroupInfo(layout, handles)
        return BindGroup(handle)
    }

    /** Makes a pipeline that draws to surfaces and textures of the format [color]. Without [blend], it replaces colors. */
    public fun renderPipeline(shader: RenderShader, color: Format, blend: Blend? = null): RenderPipeline {
        val handle = pipelines.add(backend.createRenderPipeline(shader, color, blend), shader.name)
        pipelineInfos = pipelineInfos.copyOf(pipelines.capacity)
        pipelineInfos[pipelines.index(handle)] = PipelineInfo(shader.groups.toTypedArray(), color)
        return RenderPipeline(handle)
    }

    public fun destroy(buffer: Buffer): Unit = buffers.free(buffer.handle, backend.currentFrame)
    public fun destroy(texture: Texture): Unit = textures.free(texture.handle, backend.currentFrame)
    public fun destroy(sampler: Sampler): Unit = samplers.free(sampler.handle, backend.currentFrame)
    public fun destroy(group: BindGroup): Unit = groups.free(group.handle, backend.currentFrame)
    public fun destroy(pipeline: RenderPipeline): Unit = pipelines.free(pipeline.handle, backend.currentFrame)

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

    /** Works on textures and buffers without showing anything. Waits if the GPU is too far behind. */
    public inline fun frame(draw: Frame.() -> Unit) {
        val frame = beginFrame(null)!!
        try {
            frame.draw()
        } finally {
            endFrame()
        }
    }

    @PublishedApi
    internal fun beginFrame(surface: Surface?): Frame? {
        check(!isInFrame) { "A frame can't be drawn inside of another one" }
        check(surface == null || surface in surfaces) { "The surface was closed, or belongs to another device" }
        if (!backend.beginFrame(surface?.backend)) return null
        isInFrame = true
        val completed = backend.completedFrame
        // Groups first, because they have the others in them.
        groups.destroyUnused(completed)
        pipelines.destroyUnused(completed)
        samplers.destroyUnused(completed)
        textures.destroyUnused(completed)
        buffers.destroyUnused(completed)
        uniforms.beginFrame()
        recorder.beginFrame()
        frame.begin(surface)
        return frame
    }

    @PublishedApi
    internal fun endFrame() {
        isInFrame = false
        frame.end()
        recorder.flush()
        backend.endFrame()
    }

    /** Gets the pixels of [texture], row by row from the top. Waits for the GPU, so it isn't for use in every frame. */
    public fun read(texture: Texture): ByteArray {
        val index = textures.index(texture.handle)
        check(recorder.textureUses.wasUsed(index)) { "${textures.describe(index)} has no content" }
        val info = textureInfos[index]!!
        val size = info.width * info.height * info.format.bytesPerPixel
        val buffer = buffer(size.toLong(), MemoryKind.Readback, "readback")
        val bufferIndex = buffers.index(buffer.handle)
        frame {
            recorder.useTexture(index, Use.COPY_SOURCE)
            recorder.useBuffer(bufferIndex, Use.COPY_DESTINATION)
            recorder.copies.copyTextureToBuffer(textures.native(index), buffers.native(bufferIndex), 0)
            recorder.useBuffer(bufferIndex, Use.CPU_READ)
        }
        backend.waitIdle()
        return getBytes(backend.mappedAddress(buffers.native(bufferIndex)), size).also { destroy(buffer) }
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
        for (pool in arrayOf(groups, pipelines, samplers, textures, buffers)) pool.close()
        uniforms.close()
        recorder.close()
        backend.close()
    }
}

internal class TextureInfo(val width: Int, val height: Int, val format: Format, val isTarget: Boolean)

/** [resources] are the handles for the entries of [layout]. */
internal class GroupInfo(val layout: BindGroupLayout, val resources: LongArray)

internal class PipelineInfo(val groups: Array<BindGroupLayout>, val colorFormat: Format)
