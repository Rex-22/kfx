package dev.ruben.kfx.vulkan

import io.technoirlab.volk.*
import kotlinx.cinterop.*

/** The device, and the one queue that does everything. */
internal class Gpu(instance: VkInstance) : AutoCloseable {
    val physical: VkPhysicalDevice
    val queueFamily: UInt
    val device: VkDevice
    val queue: VkQueue

    init {
        val (physical, queueFamily) = choose(instance)
        this.physical = physical
        this.queueFamily = queueFamily
        memScoped {
            val priority = alloc<FloatVar> { value = 1f }
            val queueInfo = alloc<VkDeviceQueueCreateInfo> {
                sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO
                queueFamilyIndex = queueFamily
                queueCount = 1u
                pQueuePriorities = priority.ptr
            }
            val features = Features(this)
            features.v11.shaderDrawParameters = VK_TRUE
            features.v12.timelineSemaphore = VK_TRUE
            features.v13.synchronization2 = VK_TRUE
            features.v13.dynamicRendering = VK_TRUE
            val info = alloc<VkDeviceCreateInfo> {
                sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO
                pNext = features.all.ptr
                queueCreateInfoCount = 1u
                pQueueCreateInfos = queueInfo.ptr
                enabledExtensionCount = 1u
                ppEnabledExtensionNames = allocArrayOf(VK_KHR_SWAPCHAIN_EXTENSION_NAME.cstr.ptr)
            }
            val device = alloc<VkDeviceVar>()
            checkVk(vkCreateDevice!!(physical, info.ptr, null, device.ptr), "vkCreateDevice")
            // Loads the functions of the driver itself, which saves a jump for each call. It allows one device at a time.
            volkLoadDevice(device.value)
            val queue = alloc<VkQueueVar>()
            vkGetDeviceQueue!!(device.value, queueFamily, 0u, queue.ptr)
            this@Gpu.device = device.value!!
            this@Gpu.queue = queue.value!!
        }
    }

    override fun close() = vkDestroyDevice!!(device, null)

    private class Features(scope: MemScope) {
        val v13 = scope.alloc<VkPhysicalDeviceVulkan13Features> {
            sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES
        }
        val v12 = scope.alloc<VkPhysicalDeviceVulkan12Features> {
            sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES
            pNext = v13.ptr
        }

        // Slang uses it for SV_VertexID and SV_InstanceID.
        val v11 = scope.alloc<VkPhysicalDeviceVulkan11Features> {
            sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES
            pNext = v12.ptr
        }
        val all = scope.alloc<VkPhysicalDeviceFeatures2> {
            sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2
            pNext = v11.ptr
        }
    }

    private companion object {
        /** The best GPU that has everything needed, with its queue family. Prefers a graphics card to a built-in GPU. */
        fun choose(instance: VkInstance): Pair<VkPhysicalDevice, UInt> = memScoped {
            val count = alloc<UIntVar>()
            checkVk(vkEnumeratePhysicalDevices!!(instance, count.ptr, null), "vkEnumeratePhysicalDevices")
            val devices = allocArray<VkPhysicalDeviceVar>(count.value.toInt())
            checkVk(vkEnumeratePhysicalDevices!!(instance, count.ptr, devices), "vkEnumeratePhysicalDevices")
            (0 until count.value.toInt()).map { devices[it]!! }
                .filter { isSupported(it) }
                .mapNotNull { device -> queueFamily(device)?.let { device to it } }
                .minByOrNull { (device, _) ->
                    when (properties(device).deviceType) {
                        VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> 0
                        VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> 1
                        else -> 2
                    }
                } ?: error("No GPU here supports what kfx needs of Vulkan 1.3")
        }

        private fun MemScope.properties(device: VkPhysicalDevice) =
            alloc<VkPhysicalDeviceProperties>().also { vkGetPhysicalDeviceProperties!!(device, it.ptr) }

        private fun MemScope.isSupported(device: VkPhysicalDevice): Boolean {
            if (properties(device).apiVersion < VK_API_VERSION_1_3) return false
            val features = Features(this)
            vkGetPhysicalDeviceFeatures2!!(device, features.all.ptr)
            return features.v11.shaderDrawParameters == VK_TRUE && features.v12.timelineSemaphore == VK_TRUE &&
                features.v13.synchronization2 == VK_TRUE && features.v13.dynamicRendering == VK_TRUE
        }

        private fun MemScope.queueFamily(device: VkPhysicalDevice): UInt? {
            val count = alloc<UIntVar>()
            vkGetPhysicalDeviceQueueFamilyProperties!!(device, count.ptr, null)
            val families = allocArray<VkQueueFamilyProperties>(count.value.toInt())
            vkGetPhysicalDeviceQueueFamilyProperties!!(device, count.ptr, families)
            return (0u until count.value).firstOrNull {
                families[it.toInt()].queueFlags and VK_QUEUE_GRAPHICS_BIT != 0u && canPresent(device, it)
            }
        }
    }
}

internal fun createSemaphore(device: VkDevice, timeline: Boolean = false): VkSemaphore = memScoped {
    val type = alloc<VkSemaphoreTypeCreateInfo> {
        sType = VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO
        semaphoreType = VK_SEMAPHORE_TYPE_TIMELINE
    }
    val info = alloc<VkSemaphoreCreateInfo> {
        sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO
        if (timeline) pNext = type.ptr
    }
    val semaphore = alloc<VkSemaphoreVar>()
    checkVk(vkCreateSemaphore!!(device, info.ptr, null, semaphore.ptr), "vkCreateSemaphore")
    semaphore.value!!
}
