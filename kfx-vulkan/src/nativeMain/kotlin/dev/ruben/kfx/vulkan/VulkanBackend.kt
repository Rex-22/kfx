package dev.ruben.kfx.vulkan

import dev.ruben.kfx.Format
import dev.ruben.kfx.RenderShader
import dev.ruben.kfx.WindowHandle
import dev.ruben.kfx.backend.Backend
import dev.ruben.kfx.backend.BackendFactory
import dev.ruben.kfx.backend.BackendSurface
import dev.ruben.kfx.backend.CommandStream
import io.technoirlab.volk.*
import kotlinx.cinterop.*

/** Vulkan 1.3. Only one device can exist at a time. */
public object VulkanBackend : BackendFactory {
    override fun create(validation: Boolean): Backend = VulkanDevice(validation)
}

private const val FRAMES_IN_FLIGHT = 2

/**
 * Everything that a frame passes to Vulkan is allocated once, in [memory], and changed for each frame. So a frame
 * allocates nothing, neither in Kotlin nor in C.
 */
private class VulkanDevice(validation: Boolean) : Backend {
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
    private val buffers = pools.map(::allocateCommandBuffer)
    private val acquired = List(FRAMES_IN_FLIGHT) { createSemaphore(device) }
    private val pipelineLayout = createPipelineLayout()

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
        it[1].semaphore = timeline
    }
    private val submit = memory.alloc<VkSubmitInfo2> {
        sType = VK_STRUCTURE_TYPE_SUBMIT_INFO_2
        waitSemaphoreInfoCount = 1u
        pWaitSemaphoreInfos = submitWait.ptr
        commandBufferInfoCount = 1u
        pCommandBufferInfos = submittedBuffer.ptr
        signalSemaphoreInfoCount = 2u
        pSignalSemaphoreInfos = submitSignals
    }

    private lateinit var target: Swapchain
    private var layout: VkImageLayout = VK_IMAGE_LAYOUT_UNDEFINED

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

    override fun createRenderPipeline(shader: RenderShader, colorFormat: Format): Long =
        createRenderPipeline(device, pipelineLayout, shader, colorFormat).toLong()

    override fun destroyRenderPipeline(pipeline: Long) = vkDestroyPipeline!!(device, pipeline.toCPointer(), null)

    override fun beginFrame(surface: BackendSurface): Boolean {
        val frame = currentFrame + 1
        if (frame > FRAMES_IN_FLIGHT) {
            timelineValue.value = (frame - FRAMES_IN_FLIGHT).toULong()
            checkVk(vkWaitSemaphores!!(device, timelineWait.ptr, ULong.MAX_VALUE), "vkWaitSemaphores")
        }
        val swapchain = surface as Swapchain
        if (!swapchain.acquire(acquired[(frame % FRAMES_IN_FLIGHT).toInt()])) return false
        currentFrame = frame
        target = swapchain
        layout = VK_IMAGE_LAYOUT_UNDEFINED
        checkVk(vkResetCommandPool!!(device, pools[slot], 0u), "vkResetCommandPool")
        checkVk(vkBeginCommandBuffer!!(buffers[slot], beginInfo.ptr), "vkBeginCommandBuffer")
        return true
    }

    override fun renderPass(
        clear: Boolean, red: Float, green: Float, blue: Float, alpha: Float, commands: CommandStream,
    ) {
        val buffer = buffers[slot]
        transition(
            VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
            VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
            VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT or VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
        )
        attachment.imageView = target.view
        attachment.loadOp = if (clear) VK_ATTACHMENT_LOAD_OP_CLEAR else VK_ATTACHMENT_LOAD_OP_LOAD
        val color = attachment.clearValue.color.float32
        color[0] = red
        color[1] = green
        color[2] = blue
        color[3] = alpha
        rendering.renderArea.extent.width = target.width.toUInt()
        rendering.renderArea.extent.height = target.height.toUInt()
        // Upside down, because Y points down in Vulkan and up in kfx.
        viewport.y = target.height.toFloat()
        viewport.width = target.width.toFloat()
        viewport.height = -target.height.toFloat()
        vkCmdBeginRendering!!(buffer, rendering.ptr)
        vkCmdSetViewport!!(buffer, 0u, 1u, viewport.ptr)
        vkCmdSetScissor!!(buffer, 0u, 1u, rendering.renderArea.ptr)
        run(buffer, commands)
        vkCmdEndRendering!!(buffer)
    }

    private fun run(buffer: VkCommandBuffer, commands: CommandStream) {
        val words = commands.words
        var at = 0
        while (at < commands.size) {
            when (words[at]) {
                CommandStream.SET_PIPELINE -> {
                    vkCmdBindPipeline!!(buffer, VK_PIPELINE_BIND_POINT_GRAPHICS, words[at + 1].toCPointer())
                    at += 2
                }
                CommandStream.DRAW -> {
                    val counts = words[at + 1]
                    val starts = words[at + 2]
                    vkCmdDraw!!(
                        buffer, counts.toUInt(), (counts ushr 32).toUInt(), starts.toUInt(), (starts ushr 32).toUInt(),
                    )
                    at += 3
                }
                else -> error("Unknown command ${words[at]}")
            }
        }
    }

    /** Makes the image ready for its next use. Until now it was drawn to, or acquired, which the submit waits for. */
    private fun transition(to: VkImageLayout, stages: VkPipelineStageFlags2, access: VkAccessFlags2) {
        barrier.srcStageMask = VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT
        barrier.srcAccessMask =
            if (layout == VK_IMAGE_LAYOUT_UNDEFINED) 0u else VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT
        barrier.dstStageMask = stages
        barrier.dstAccessMask = access
        barrier.oldLayout = layout
        barrier.newLayout = to
        barrier.image = target.image
        vkCmdPipelineBarrier2!!(buffers[slot], dependency.ptr)
        layout = to
    }

    override fun endFrame() {
        val buffer = buffers[slot]
        transition(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_PIPELINE_STAGE_2_NONE, 0u)
        checkVk(vkEndCommandBuffer!!(buffer), "vkEndCommandBuffer")
        submittedBuffer.commandBuffer = buffer
        submitWait.semaphore = acquired[slot]
        submitSignals[0].semaphore = target.rendered
        submitSignals[1].value = currentFrame.toULong()
        checkVk(vkQueueSubmit2!!(gpu.queue, 1u, submit.ptr, null), "vkQueueSubmit2")
        target.present()
    }

    override fun waitIdle() = checkVk(vkDeviceWaitIdle!!(device), "vkDeviceWaitIdle")

    override fun close() {
        vkDestroyPipelineLayout!!(device, pipelineLayout, null)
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

    private fun createPipelineLayout(): VkPipelineLayout = memScoped {
        val info = alloc<VkPipelineLayoutCreateInfo> { sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO }
        val layout = alloc<VkPipelineLayoutVar>()
        checkVk(vkCreatePipelineLayout!!(device, info.ptr, null, layout.ptr), "vkCreatePipelineLayout")
        layout.value!!
    }
}
