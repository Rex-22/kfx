package dev.ruben.kfx.vulkan

import dev.ruben.kfx.backend.BarrierList
import dev.ruben.kfx.backend.Use
import io.technoirlab.volk.*
import kotlinx.cinterop.*

private const val MAX_IMAGES = 32

/** Turns uses into the stages, accesses and layouts of Vulkan. */
internal class BarrierWriter(
    memory: Arena,
    private val textures: ObjectTable<VulkanTexture>,
) {
    private val images = memory.allocArray<VkImageMemoryBarrier2>(MAX_IMAGES).also {
        for (i in 0 until MAX_IMAGES) {
            it[i].sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2
            it[i].srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED
            it[i].dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED
            it[i].subresourceRange.setToWholeColorImage()
        }
    }

    // One for all buffers together. Drivers do the same with a barrier for each.
    private val buffers = memory.alloc<VkMemoryBarrier2> { sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER_2 }
    private val dependency = memory.alloc<VkDependencyInfo> {
        sType = VK_STRUCTURE_TYPE_DEPENDENCY_INFO
        pMemoryBarriers = buffers.ptr
        pImageMemoryBarriers = images
    }

    fun write(command: VkCommandBuffer, barriers: BarrierList) {
        var imageCount = 0
        var bufferFrom = 0
        var bufferTo = 0
        for (i in 0 until barriers.size) {
            val from = barriers.from(i)
            val to = barriers.to(i)
            if (!barriers.isTexture(i)) {
                bufferFrom = bufferFrom or from
                bufferTo = bufferTo or to
                continue
            }
            if (imageCount == MAX_IMAGES) {
                submit(command, imageCount, 0, 0)
                imageCount = 0
            }
            val image = images[imageCount++]
            image.srcStageMask = stages(from)
            image.srcAccessMask = writeAccess(from)
            image.dstStageMask = stages(to)
            image.dstAccessMask = access(to)
            image.oldLayout = layout(from)
            image.newLayout = layout(to)
            image.image = textures[barriers.native(i)].image
        }
        submit(command, imageCount, bufferFrom, bufferTo)
    }

    private fun submit(command: VkCommandBuffer, imageCount: Int, bufferFrom: Int, bufferTo: Int) {
        buffers.srcStageMask = stages(bufferFrom)
        buffers.srcAccessMask = writeAccess(bufferFrom)
        buffers.dstStageMask = stages(bufferTo)
        buffers.dstAccessMask = access(bufferTo)
        dependency.memoryBarrierCount = if (bufferTo == 0) 0u else 1u
        dependency.imageMemoryBarrierCount = imageCount.toUInt()
        vkCmdPipelineBarrier2!!(command, dependency.ptr)
    }

    private fun stages(uses: Int): VkPipelineStageFlags2 {
        var stages = VK_PIPELINE_STAGE_2_NONE
        if (uses and (Use.COPY_SOURCE or Use.COPY_DESTINATION) != 0) stages = stages or VK_PIPELINE_STAGE_2_COPY_BIT
        if (uses and Use.SHADER_READ != 0) {
            stages = stages or VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT or VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
        }
        if (uses and Use.COLOR_TARGET != 0) stages = stages or VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT
        if (uses and Use.CPU_READ != 0) stages = stages or VK_PIPELINE_STAGE_2_HOST_BIT
        return stages
    }

    private fun access(uses: Int): VkAccessFlags2 {
        var access = writeAccess(uses)
        if (uses and Use.COPY_SOURCE != 0) access = access or VK_ACCESS_2_TRANSFER_READ_BIT
        if (uses and Use.SHADER_READ != 0) access = access or VK_ACCESS_2_SHADER_READ_BIT
        if (uses and Use.COLOR_TARGET != 0) access = access or VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT
        if (uses and Use.CPU_READ != 0) access = access or VK_ACCESS_2_HOST_READ_BIT
        return access
    }

    /** Only what was written has to be made visible to others. */
    private fun writeAccess(uses: Int): VkAccessFlags2 {
        var access = VK_ACCESS_2_NONE
        if (uses and Use.COPY_DESTINATION != 0) access = access or VK_ACCESS_2_TRANSFER_WRITE_BIT
        if (uses and Use.COLOR_TARGET != 0) access = access or VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT
        return access
    }

    private fun layout(use: Int): VkImageLayout = when (use) {
        0 -> VK_IMAGE_LAYOUT_UNDEFINED
        Use.COPY_SOURCE -> VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL
        Use.COPY_DESTINATION -> VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL
        Use.SHADER_READ -> VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL
        Use.COLOR_TARGET -> VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL
        else -> error("Textures can't be used as $use")
    }
}
