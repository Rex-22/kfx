package dev.ruben.kfx.vulkan

import dev.ruben.kfx.BindGroupLayout
import dev.ruben.kfx.Blend
import dev.ruben.kfx.Filter
import dev.ruben.kfx.Format
import dev.ruben.kfx.ResourceKind
import dev.ruben.kfx.RenderShader
import dev.ruben.kfx.WindowHandle
import dev.ruben.kfx.backend.Backend
import dev.ruben.kfx.backend.BackendFactory
import dev.ruben.kfx.backend.BackendSurface
import dev.ruben.kfx.backend.BarrierList
import dev.ruben.kfx.backend.CommandStream
import dev.ruben.kfx.backend.MemoryKind
import dev.ruben.kfx.vulkan.playback.KfxFunctions
import dev.ruben.kfx.vulkan.playback.KfxGroup
import dev.ruben.kfx.vulkan.playback.KfxPipeline
import dev.ruben.kfx.vulkan.playback.kfxPlay
import io.technoirlab.volk.*
import kotlinx.cinterop.*

/** Vulkan 1.3. Only one device can exist at a time. */
public object VulkanBackend : BackendFactory {
    override fun create(validation: Boolean): Backend = VulkanDevice(validation)
}

private const val FRAMES_IN_FLIGHT = 2
private const val WAIT_FOREVER = ULong.MAX_VALUE

/**
 * Everything that a frame passes to Vulkan is allocated once, in [memory], and changed for each frame. So a frame
 * allocates nothing, neither in Kotlin nor in C.
 */
private class VulkanDevice(private val validation: Boolean) : Backend {
    private val memory = Arena()
    private val instance = Instance(validation)
    private val gpu = Gpu(instance.handle)
    private val device = gpu.device

    /** Counts the frames that the GPU has finished. */
    private val timeline = createSemaphore(device, timeline = true)
    private val timelines = memory.allocArray<VkSemaphoreVar>(1).also { it[0] = timeline }
    private val timelineValue = memory.alloc<ULongVar>()
    private val timelineWait = memory.alloc<VkSemaphoreWaitInfo> {
        sType = VK_STRUCTURE_TYPE_SEMAPHORE_WAIT_INFO
        semaphoreCount = 1u
        pSemaphores = timelines
        pValues = timelineValue.ptr
    }

    private val pools = List(FRAMES_IN_FLIGHT) { createCommandPool() }
    private val commandBuffers = pools.map(::allocateCommandBuffer)
    private val acquired = List(FRAMES_IN_FLIGHT) { createSemaphore(device) }

    private val gpuMemory = GpuMemory(gpu)
    private val descriptors = Descriptors(device)
    private val vulkanBuffers = ObjectTable<VulkanBuffer>()
    private val textures = ObjectTable<VulkanTexture>()
    private val barrierWriter = BarrierWriter(memory, textures)

    private val beginInfo = memory.alloc<VkCommandBufferBeginInfo> {
        sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO
        flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT
    }
    private val barrier = memory.alloc<VkImageMemoryBarrier2> {
        sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2
        srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED
        dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED
        subresourceRange.setToWholeColorImage()
    }
    private val dependency = memory.alloc<VkDependencyInfo> {
        sType = VK_STRUCTURE_TYPE_DEPENDENCY_INFO
        imageMemoryBarrierCount = 1u
        pImageMemoryBarriers = barrier.ptr
    }
    private val attachment = memory.alloc<VkRenderingAttachmentInfo> {
        sType = VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO
        imageLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL
        storeOp = VK_ATTACHMENT_STORE_OP_STORE
    }
    private val rendering = memory.alloc<VkRenderingInfo> {
        sType = VK_STRUCTURE_TYPE_RENDERING_INFO
        layerCount = 1u
        colorAttachmentCount = 1u
        pColorAttachments = attachment.ptr
    }
    private val playback = memory.alloc<KfxFunctions> {
        bindPipeline = vkCmdBindPipeline!!.reinterpret()
        bindDescriptorSets = vkCmdBindDescriptorSets!!.reinterpret()
        draw = vkCmdDraw!!.reinterpret()
    }
    private val bufferCopy = memory.alloc<VkBufferCopy>()
    private val imageCopy = memory.alloc<VkBufferImageCopy> {
        imageSubresource.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT
        imageSubresource.layerCount = 1u
        imageExtent.depth = 1u
    }
    private val viewport = memory.alloc<VkViewport> { maxDepth = 1f }

    private val submittedBuffer = memory.alloc<VkCommandBufferSubmitInfo> {
        sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_SUBMIT_INFO
    }
    private val submitWait = memory.alloc<VkSemaphoreSubmitInfo> {
        sType = VK_STRUCTURE_TYPE_SEMAPHORE_SUBMIT_INFO
        stageMask = VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT
    }
    private val submitSignals = memory.allocArray<VkSemaphoreSubmitInfo>(2).also {
        for (i in 0..1) {
            it[i].sType = VK_STRUCTURE_TYPE_SEMAPHORE_SUBMIT_INFO
            it[i].stageMask = VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT
        }
        it[0].semaphore = timeline
    }
    private val submit = memory.alloc<VkSubmitInfo2> {
        sType = VK_STRUCTURE_TYPE_SUBMIT_INFO_2
        pWaitSemaphoreInfos = submitWait.ptr
        commandBufferInfoCount = 1u
        pCommandBufferInfos = submittedBuffer.ptr
        pSignalSemaphoreInfos = submitSignals
    }

    /** What this frame is shown on, if anything. */
    private var surface: Swapchain? = null
    private var layout: VkImageLayout = VK_IMAGE_LAYOUT_UNDEFINED

    override val framesInFlight get() = FRAMES_IN_FLIGHT
    override var currentFrame = 0L
        private set
    override val completedFrame: Long
        get() {
            checkVk(vkGetSemaphoreCounterValue!!(device, timeline, timelineValue.ptr), "vkGetSemaphoreCounterValue")
            return timelineValue.value.toLong()
        }
    override val validationMessages: Int get() = instance.validationMessages

    private val slot: Int get() = (currentFrame % FRAMES_IN_FLIGHT).toInt()

    override fun createSurface(window: WindowHandle): BackendSurface =
        Swapchain(instance.handle, gpu, createWindowSurface(instance.handle, window))

    override fun createBuffer(size: Long, memory: MemoryKind, name: String?): Long {
        val buffer = createBuffer(gpu, gpuMemory, size, memory)
        setName(VK_OBJECT_TYPE_BUFFER, buffer.handle, name)
        return vulkanBuffers.add(buffer)
    }

    override fun destroyBuffer(buffer: Long) {
        val old = vulkanBuffers.remove(buffer)
        vkDestroyBuffer!!(device, old.handle, null)
        gpuMemory.free(old.allocation)
    }

    override fun mappedAddress(buffer: Long): Long = vulkanBuffers[buffer].address

    override fun createTexture(width: Int, height: Int, format: Format, isTarget: Boolean, name: String?): Long {
        val texture = createTexture(gpu, gpuMemory, width, height, format, isTarget)
        setName(VK_OBJECT_TYPE_IMAGE, texture.image, name)
        return textures.add(texture)
    }

    override fun destroyTexture(texture: Long) {
        val old = textures.remove(texture)
        vkDestroyImageView!!(device, old.view, null)
        vkDestroyImage!!(device, old.image, null)
        gpuMemory.free(old.allocation)
    }

    /** Shows [name] in messages and in tools such as RenderDoc. */
    private fun setName(type: VkObjectType, handle: CPointer<*>, name: String?) {
        if (!validation || name == null) return
        memScoped {
            val info = alloc<VkDebugUtilsObjectNameInfoEXT> {
                sType = VK_STRUCTURE_TYPE_DEBUG_UTILS_OBJECT_NAME_INFO_EXT
                objectType = type
                objectHandle = handle.toLong().toULong()
                pObjectName = name.cstr.ptr
            }
            checkVk(vkSetDebugUtilsObjectNameEXT!!(device, info.ptr), "vkSetDebugUtilsObjectNameEXT")
        }
    }

    override fun createSampler(filter: Filter): Long = createSampler(device, filter).toLong()

    override fun destroySampler(sampler: Long) = vkDestroySampler!!(device, sampler.toCPointer(), null)

    override fun createBindGroup(layout: BindGroupLayout, uniforms: Long, resources: LongArray): Long =
        descriptors.create(layout, vulkanBuffers[uniforms].handle) { i, buffer, image ->
            when (layout.entries[i].kind) {
                ResourceKind.StorageBuffer -> {
                    buffer.buffer = vulkanBuffers[resources[i]].handle
                    buffer.range = VK_WHOLE_SIZE
                }
                ResourceKind.Texture -> {
                    image.imageView = textures[resources[i]].view
                    image.imageLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL
                }
                ResourceKind.Sampler -> image.sampler = resources[i].toCPointer()
            }
        }.ptr.toLong()

    override fun destroyBindGroup(group: Long) = descriptors.free(group.toCPointer<KfxGroup>()!!.pointed)

    override fun createRenderPipeline(shader: RenderShader, colorFormat: Format, blend: Blend?): Long {
        val layout = createPipelineLayout(device, shader.groups.map(descriptors::layout))
        val pipeline = createRenderPipeline(device, layout, shader, colorFormat, blend)
        return nativeHeap.alloc<KfxPipeline> {
            this.pipeline = pipeline
            this.layout = layout
        }.ptr.toLong()
    }

    override fun destroyRenderPipeline(pipeline: Long) {
        val old = pipeline.toCPointer<KfxPipeline>()!!.pointed
        vkDestroyPipeline!!(device, old.pipeline?.reinterpret(), null)
        vkDestroyPipelineLayout!!(device, old.layout?.reinterpret(), null)
        nativeHeap.free(old)
    }

    override fun beginFrame(surface: BackendSurface?): Boolean {
        val frame = currentFrame + 1
        if (frame > FRAMES_IN_FLIGHT) {
            timelineValue.value = (frame - FRAMES_IN_FLIGHT).toULong()
            checkVk(vkWaitSemaphores!!(device, timelineWait.ptr, WAIT_FOREVER), "vkWaitSemaphores")
        }
        val swapchain = surface as Swapchain?
        if (swapchain != null && !swapchain.acquire(acquired[(frame % FRAMES_IN_FLIGHT).toInt()])) return false
        currentFrame = frame
        this.surface = swapchain
        layout = VK_IMAGE_LAYOUT_UNDEFINED
        checkVk(vkResetCommandPool!!(device, pools[slot], 0u), "vkResetCommandPool")
        checkVk(vkBeginCommandBuffer!!(commandBuffers[slot], beginInfo.ptr), "vkBeginCommandBuffer")
        return true
    }

    override fun barriers(barriers: BarrierList) = barrierWriter.write(commandBuffers[slot], barriers)

    override fun copy(commands: CommandStream) {
        val buffer = commandBuffers[slot]
        val words = commands.words
        var at = 0
        while (at < commands.size) {
            when (words[at]) {
                CommandStream.COPY_BUFFER -> {
                    bufferCopy.srcOffset = words[at + 2].toULong()
                    bufferCopy.dstOffset = words[at + 4].toULong()
                    bufferCopy.size = words[at + 5].toULong()
                    val source = vulkanBuffers[words[at + 1]].handle
                    vkCmdCopyBuffer!!(buffer, source, vulkanBuffers[words[at + 3]].handle, 1u, bufferCopy.ptr)
                    at += 6
                }
                CommandStream.COPY_BUFFER_TO_TEXTURE, CommandStream.COPY_TEXTURE_TO_BUFFER -> {
                    val other = vulkanBuffers[words[at + 1]].handle
                    val texture = textures[words[at + 3]]
                    imageCopy.bufferOffset = words[at + 2].toULong()
                    imageCopy.imageExtent.width = texture.width.toUInt()
                    imageCopy.imageExtent.height = texture.height.toUInt()
                    if (words[at] == CommandStream.COPY_BUFFER_TO_TEXTURE) {
                        val layout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL
                        vkCmdCopyBufferToImage!!(buffer, other, texture.image, layout, 1u, imageCopy.ptr)
                    } else {
                        val layout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL
                        vkCmdCopyImageToBuffer!!(buffer, texture.image, layout, other, 1u, imageCopy.ptr)
                    }
                    at += 4
                }
                else -> error("Unknown command ${words[at]}")
            }
        }
    }

    override fun renderPass(
        target: Long, clear: Boolean, red: Float, green: Float, blue: Float, alpha: Float, commands: CommandStream,
    ) {
        val buffer = commandBuffers[slot]
        val width: Int
        val height: Int
        if (target == 0L) {
            val surface = surface!!
            transition(
                surface,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT or VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
            )
            attachment.imageView = surface.view
            width = surface.width
            height = surface.height
        } else {
            val texture = textures[target]
            attachment.imageView = texture.view
            width = texture.width
            height = texture.height
        }
        attachment.loadOp = if (clear) VK_ATTACHMENT_LOAD_OP_CLEAR else VK_ATTACHMENT_LOAD_OP_LOAD
        val color = attachment.clearValue.color.float32
        color[0] = red
        color[1] = green
        color[2] = blue
        color[3] = alpha
        rendering.renderArea.extent.width = width.toUInt()
        rendering.renderArea.extent.height = height.toUInt()
        // Upside down, because Y points down in Vulkan and up in kfx.
        viewport.y = height.toFloat()
        viewport.width = width.toFloat()
        viewport.height = -height.toFloat()
        vkCmdBeginRendering!!(buffer, rendering.ptr)
        vkCmdSetViewport!!(buffer, 0u, 1u, viewport.ptr)
        vkCmdSetScissor!!(buffer, 0u, 1u, rendering.renderArea.ptr)
        run(buffer, commands)
        vkCmdEndRendering!!(buffer)
    }

    private fun run(buffer: VkCommandBuffer, commands: CommandStream) {
        if (commands.size == 0) return
        val unknown = commands.words.usePinned { kfxPlay(playback.ptr, buffer, it.addressOf(0), commands.size) }
        check(unknown == 0L) { "Unknown command $unknown" }
    }

    /**
     * Makes the image of [surface] ready for its next use. Until now it was drawn to, or acquired, which the submit waits
     * for.
     */
    private fun transition(surface: Swapchain, to: VkImageLayout, stages: VkPipelineStageFlags2, access: VkAccessFlags2) {
        barrier.srcStageMask = VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT
        barrier.srcAccessMask =
            if (layout == VK_IMAGE_LAYOUT_UNDEFINED) 0u else VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT
        barrier.dstStageMask = stages
        barrier.dstAccessMask = access
        barrier.oldLayout = layout
        barrier.newLayout = to
        barrier.image = surface.image
        vkCmdPipelineBarrier2!!(commandBuffers[slot], dependency.ptr)
        layout = to
    }

    override fun endFrame() {
        val buffer = commandBuffers[slot]
        val surface = surface
        if (surface != null) transition(surface, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_PIPELINE_STAGE_2_NONE, 0u)
        checkVk(vkEndCommandBuffer!!(buffer), "vkEndCommandBuffer")
        submittedBuffer.commandBuffer = buffer
        submitSignals[0].value = currentFrame.toULong()
        if (surface != null) {
            submitWait.semaphore = acquired[slot]
            submitSignals[1].semaphore = surface.rendered
        }
        submit.waitSemaphoreInfoCount = if (surface != null) 1u else 0u
        submit.signalSemaphoreInfoCount = if (surface != null) 2u else 1u
        checkVk(vkQueueSubmit2!!(gpu.queue, 1u, submit.ptr, null), "vkQueueSubmit2")
        surface?.present()
        this.surface = null
    }

    override fun waitIdle() = checkVk(vkDeviceWaitIdle!!(device), "vkDeviceWaitIdle")

    override fun close() {
        descriptors.close()
        gpuMemory.close()
        for (pool in pools) vkDestroyCommandPool!!(device, pool, null)
        for (semaphore in acquired) vkDestroySemaphore!!(device, semaphore, null)
        vkDestroySemaphore!!(device, timeline, null)
        gpu.close()
        instance.close()
        memory.clear()
    }

    private fun createCommandPool(): VkCommandPool = memScoped {
        val info = alloc<VkCommandPoolCreateInfo> {
            sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO
            flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT
            queueFamilyIndex = gpu.queueFamily
        }
        val pool = alloc<VkCommandPoolVar>()
        checkVk(vkCreateCommandPool!!(device, info.ptr, null, pool.ptr), "vkCreateCommandPool")
        pool.value!!
    }

    private fun allocateCommandBuffer(pool: VkCommandPool): VkCommandBuffer = memScoped {
        val info = alloc<VkCommandBufferAllocateInfo> {
            sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO
            commandPool = pool
            level = VK_COMMAND_BUFFER_LEVEL_PRIMARY
            commandBufferCount = 1u
        }
        val buffer = alloc<VkCommandBufferVar>()
        checkVk(vkAllocateCommandBuffers!!(device, info.ptr, buffer.ptr), "vkAllocateCommandBuffers")
        buffer.value!!
    }
}
