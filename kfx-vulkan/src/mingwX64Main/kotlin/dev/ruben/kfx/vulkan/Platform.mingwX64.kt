package dev.ruben.kfx.vulkan

import dev.ruben.kfx.WindowHandle
import io.technoirlab.volk.*
import kotlinx.cinterop.*

internal actual val windowExtension: String get() = VK_KHR_WIN32_SURFACE_EXTENSION_NAME

internal actual fun createWindowSurface(instance: VkInstance, window: WindowHandle): VkSurfaceKHR = memScoped {
    val handle = window as WindowHandle.Win32
    val info = alloc<VkWin32SurfaceCreateInfoKHR> {
        sType = VK_STRUCTURE_TYPE_WIN32_SURFACE_CREATE_INFO_KHR
        hwnd = handle.hwnd.toCPointer()
        hinstance = handle.hinstance.toCPointer()
    }
    val surface = alloc<VkSurfaceKHRVar>()
    checkVk(vkCreateWin32SurfaceKHR!!(instance, info.ptr, null, surface.ptr), "vkCreateWin32SurfaceKHR")
    surface.value!!
}

internal actual fun canPresent(device: VkPhysicalDevice, queueFamily: UInt): Boolean =
    vkGetPhysicalDeviceWin32PresentationSupportKHR!!(device, queueFamily) == VK_TRUE
