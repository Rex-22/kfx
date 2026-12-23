package dev.ruben.kfx.vulkan

import dev.ruben.kfx.WindowHandle
import io.technoirlab.volk.VkInstance
import io.technoirlab.volk.VkPhysicalDevice
import io.technoirlab.volk.VkSurfaceKHR

/** The instance extension for the windows of this system. */
internal expect val windowExtension: String

internal expect fun createWindowSurface(instance: VkInstance, window: WindowHandle): VkSurfaceKHR

internal expect fun canPresent(device: VkPhysicalDevice, queueFamily: UInt): Boolean
