package dev.ruben.kfx.vulkan

import dev.ruben.kfx.Filter
import dev.ruben.kfx.Format
import dev.ruben.kfx.backend.MemoryKind
import io.technoirlab.volk.*
import kotlinx.cinterop.*

/** [address] is where the CPU finds it, or 0. */
internal class VulkanBuffer(val handle: VkBuffer, val allocation: Allocation, val address: Long)

internal class VulkanTexture(
    val image: VkImage, val view: VkImageView, val allocation: Allocation, val width: Int, val height: Int,
)

internal fun createBuffer(gpu: Gpu, memory: GpuMemory, size: Long, kind: MemoryKind): VulkanBuffer = memScoped {
    val info = alloc<VkBufferCreateInfo> {
        sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO
        this.size = size.toULong()
        // Unlike for images, drivers make no use of knowing less.
        usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT or VK_BUFFER_USAGE_TRANSFER_DST_BIT or
            VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT or VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
        sharingMode = VK_SHARING_MODE_EXCLUSIVE
    }
    val buffer = alloc<VkBufferVar>()
    checkVk(vkCreateBuffer!!(gpu.device, info.ptr, null, buffer.ptr), "vkCreateBuffer")
    val requirements = alloc<VkMemoryRequirements>()
    vkGetBufferMemoryRequirements!!(gpu.device, buffer.value, requirements.ptr)
    val allocation = memory.allocate(requirements, kind, isLinear = true)
    checkVk(
        vkBindBufferMemory!!(gpu.device, buffer.value, allocation.memory, allocation.offset.toULong()),
        "vkBindBufferMemory",
    )
    val address = alloc<COpaquePointerVar>()
    if (kind != MemoryKind.Gpu) {
        checkVk(vkMapMemory!!(gpu.device, allocation.memory, 0u, VK_WHOLE_SIZE, 0u, address.ptr), "vkMapMemory")
    }
    VulkanBuffer(buffer.value!!, allocation, address.value.toLong())
}

internal fun createTexture(
    gpu: Gpu, memory: GpuMemory, width: Int, height: Int, format: Format, isTarget: Boolean,
): VulkanTexture = memScoped {
    val info = alloc<VkImageCreateInfo> {
        sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO
        imageType = VK_IMAGE_TYPE_2D
        this.format = format.toVk()
        extent.width = width.toUInt()
        extent.height = height.toUInt()
        extent.depth = 1u
        mipLevels = 1u
        arrayLayers = 1u
        samples = VK_SAMPLE_COUNT_1_BIT
        tiling = VK_IMAGE_TILING_OPTIMAL
        usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT or VK_IMAGE_USAGE_TRANSFER_DST_BIT or VK_IMAGE_USAGE_SAMPLED_BIT or
            if (isTarget) VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT else 0u
        sharingMode = VK_SHARING_MODE_EXCLUSIVE
        initialLayout = VK_IMAGE_LAYOUT_UNDEFINED
    }
    val image = alloc<VkImageVar>()
    checkVk(vkCreateImage!!(gpu.device, info.ptr, null, image.ptr), "vkCreateImage")
    val requirements = alloc<VkMemoryRequirements>()
    vkGetImageMemoryRequirements!!(gpu.device, image.value, requirements.ptr)
    val allocation = memory.allocate(requirements, MemoryKind.Gpu, isLinear = false)
    checkVk(
        vkBindImageMemory!!(gpu.device, image.value, allocation.memory, allocation.offset.toULong()),
        "vkBindImageMemory",
    )
    VulkanTexture(image.value!!, createImageView(gpu.device, image.value!!, format), allocation, width, height)
}

internal fun createImageView(device: VkDevice, image: VkImage, format: Format): VkImageView = memScoped {
    val info = alloc<VkImageViewCreateInfo> {
        sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO
        this.image = image
        viewType = VK_IMAGE_VIEW_TYPE_2D
        this.format = format.toVk()
        subresourceRange.setToWholeColorImage()
    }
    val view = alloc<VkImageViewVar>()
    checkVk(vkCreateImageView!!(device, info.ptr, null, view.ptr), "vkCreateImageView")
    view.value!!
}

internal fun VkImageSubresourceRange.setToWholeColorImage() {
    aspectMask = VK_IMAGE_ASPECT_COLOR_BIT
    levelCount = 1u
    layerCount = 1u
}

internal fun createSampler(device: VkDevice, filter: Filter): VkSampler = memScoped {
    val isLinear = filter == Filter.Linear
    val info = alloc<VkSamplerCreateInfo> {
        sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO
        magFilter = if (isLinear) VK_FILTER_LINEAR else VK_FILTER_NEAREST
        minFilter = if (isLinear) VK_FILTER_LINEAR else VK_FILTER_NEAREST
        addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE
        addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE
        addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE
    }
    val sampler = alloc<VkSamplerVar>()
    checkVk(vkCreateSampler!!(device, info.ptr, null, sampler.ptr), "vkCreateSampler")
    sampler.value!!
}
