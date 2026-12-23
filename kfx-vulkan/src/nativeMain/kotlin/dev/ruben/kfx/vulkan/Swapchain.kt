package dev.ruben.kfx.vulkan

import dev.ruben.kfx.Format
import dev.ruben.kfx.backend.BackendSurface
import io.technoirlab.volk.*
import kotlinx.cinterop.*

internal fun Format.toVk(): VkFormat = when (this) {
    Format.Bgra8UnormSrgb -> VK_FORMAT_B8G8R8A8_SRGB
    Format.Bgra8Unorm -> VK_FORMAT_B8G8R8A8_UNORM
    Format.Rgba8UnormSrgb -> VK_FORMAT_R8G8B8A8_SRGB
    Format.Rgba8Unorm -> VK_FORMAT_R8G8B8A8_UNORM
}

/** The images that a window shows. They are made again when the window changes its size. */
internal class Swapchain(
    private val instance: VkInstance,
    private val gpu: Gpu,
    private val surface: VkSurfaceKHR,
) : BackendSurface {
    private class Image(val image: VkImage, val view: VkImageView, val rendered: VkSemaphore)

    private val device = gpu.device
    private val memory = Arena()
    private val imageIndex = memory.alloc<UIntVar>()
    private val swapchains = memory.allocArray<VkSwapchainKHRVar>(1)
    private val waits = memory.allocArray<VkSemaphoreVar>(1)
    private val presentInfo = memory.alloc<VkPresentInfoKHR> {
        sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR
        waitSemaphoreCount = 1u
        pWaitSemaphores = waits
        swapchainCount = 1u
        pSwapchains = swapchains
        pImageIndices = imageIndex.ptr
    }
    private var images = emptyList<Image>()
    private var isOutdated = true

    override val format: Format
    private val colorSpace: VkColorSpaceKHR
    override var width = 0
        private set
    override var height = 0
        private set

    /** The image of this frame. */
    val image: VkImage get() = images[imageIndex.value.toInt()].image
    val view: VkImageView get() = images[imageIndex.value.toInt()].view

    /** Signaled when the image of this frame is ready to be shown. It's free again once the image is acquired again. */
    val rendered: VkSemaphore get() = images[imageIndex.value.toInt()].rendered

    init {
        memScoped {
            val count = alloc<UIntVar>()
            val function = "vkGetPhysicalDeviceSurfaceFormatsKHR"
            checkVk(vkGetPhysicalDeviceSurfaceFormatsKHR!!(gpu.physical, surface, count.ptr, null), function)
            val formats = allocArray<VkSurfaceFormatKHR>(count.value.toInt())
            checkVk(vkGetPhysicalDeviceSurfaceFormatsKHR!!(gpu.physical, surface, count.ptr, formats), function)
            val available = (0 until count.value.toInt()).associate { formats[it].format to formats[it].colorSpace }
            // In order of preference.
            format = Format.entries.firstOrNull { it.toVk() in available } ?: error("The window has no known format")
            colorSpace = available.getValue(format.toVk())
        }
    }

    /**
     * Gets the next image, and signals [acquired] once it can be drawn to. Returns `false` if the window has no size.
     */
    fun acquire(acquired: VkSemaphore): Boolean {
        while (true) {
            if (isOutdated && !recreate()) return false
            val result = vkAcquireNextImageKHR!!(device, swapchains[0], ULong.MAX_VALUE, acquired, null, imageIndex.ptr)
            if (result == VK_ERROR_OUT_OF_DATE_KHR) {
                isOutdated = true
                continue
            }
            checkVk(result, "vkAcquireNextImageKHR")
            // The image can still be used. Not using it would leave the semaphore signaled.
            if (result == VK_SUBOPTIMAL_KHR) isOutdated = true
            return true
        }
    }

    fun present() {
        waits[0] = rendered
        val result = vkQueuePresentKHR!!(gpu.queue, presentInfo.ptr)
        if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR) isOutdated = true
        else checkVk(result, "vkQueuePresentKHR")
    }

    private fun recreate(): Boolean = memScoped {
        val capabilities = alloc<VkSurfaceCapabilitiesKHR>()
        checkVk(
            vkGetPhysicalDeviceSurfaceCapabilitiesKHR!!(gpu.physical, surface, capabilities.ptr),
            "vkGetPhysicalDeviceSurfaceCapabilitiesKHR",
        )
        val extent = capabilities.currentExtent
        if (extent.width == 0u || extent.height == 0u) return false
        checkVk(vkDeviceWaitIdle!!(device), "vkDeviceWaitIdle")
        destroyImages()
        val old = swapchains[0]
        val info = alloc<VkSwapchainCreateInfoKHR> {
            sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR
            surface = this@Swapchain.surface
            minImageCount = maxOf(capabilities.minImageCount, 3u)
                .coerceAtMost(capabilities.maxImageCount.takeIf { it != 0u } ?: UInt.MAX_VALUE)
            imageFormat = format.toVk()
            imageColorSpace = colorSpace
            imageExtent.width = extent.width
            imageExtent.height = extent.height
            imageArrayLayers = 1u
            imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
            imageSharingMode = VK_SHARING_MODE_EXCLUSIVE
            preTransform = capabilities.currentTransform
            compositeAlpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
            // The only mode that always exists.
            presentMode = VK_PRESENT_MODE_FIFO_KHR
            clipped = VK_TRUE
            oldSwapchain = old
        }
        val swapchain = alloc<VkSwapchainKHRVar>()
        checkVk(vkCreateSwapchainKHR!!(device, info.ptr, null, swapchain.ptr), "vkCreateSwapchainKHR")
        if (old != null) vkDestroySwapchainKHR!!(device, old, null)
        swapchains[0] = swapchain.value
        width = extent.width.toInt()
        height = extent.height.toInt()
        val count = alloc<UIntVar>()
        checkVk(vkGetSwapchainImagesKHR!!(device, swapchain.value, count.ptr, null), "vkGetSwapchainImagesKHR")
        val handles = allocArray<VkImageVar>(count.value.toInt())
        checkVk(vkGetSwapchainImagesKHR!!(device, swapchain.value, count.ptr, handles), "vkGetSwapchainImagesKHR")
        images = List(count.value.toInt()) { Image(handles[it]!!, createView(handles[it]!!), createSemaphore(device)) }
        isOutdated = false
        true
    }

    private fun createView(image: VkImage): VkImageView = memScoped {
        val info = alloc<VkImageViewCreateInfo> {
            sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO
            this.image = image
            viewType = VK_IMAGE_VIEW_TYPE_2D
            format = this@Swapchain.format.toVk()
            subresourceRange.setToWholeColorImage()
        }
        val view = alloc<VkImageViewVar>()
        checkVk(vkCreateImageView!!(device, info.ptr, null, view.ptr), "vkCreateImageView")
        view.value!!
    }

    private fun destroyImages() {
        for (image in images) {
            vkDestroyImageView!!(device, image.view, null)
            vkDestroySemaphore!!(device, image.rendered, null)
        }
        images = emptyList()
    }

    /** The GPU has to be idle. */
    override fun close() {
        destroyImages()
        swapchains[0]?.let { vkDestroySwapchainKHR!!(device, it, null) }
        vkDestroySurfaceKHR!!(instance, surface, null)
        memory.clear()
    }
}

internal fun VkImageSubresourceRange.setToWholeColorImage() {
    aspectMask = VK_IMAGE_ASPECT_COLOR_BIT
    levelCount = 1u
    layerCount = 1u
}
