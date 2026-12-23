package dev.ruben.kfx.vulkan

import io.technoirlab.volk.*
import kotlinx.cinterop.*

private const val VALIDATION_LAYER = "VK_LAYER_KHRONOS_validation"

/** The connection to Vulkan, with the validation messages if there are any. */
internal class Instance(validation: Boolean) : AutoCloseable {
    private val messageCount = nativeHeap.alloc<IntVar>()
    private var messenger: VkDebugUtilsMessengerEXT? = null
    val handle: VkInstance

    /** Can still be read after [close], which gives messages about everything that wasn't destroyed. */
    val validationMessages: Int get() = if (isClosed) finalMessageCount else messageCount.value
    private var isClosed = false
    private var finalMessageCount = 0

    init {
        check(volkInitialize() == VK_SUCCESS) { "Vulkan isn't installed" }
        handle = memScoped {
            val extensions = listOfNotNull(
                VK_KHR_SURFACE_EXTENSION_NAME, windowExtension, VK_EXT_DEBUG_UTILS_EXTENSION_NAME.takeIf { validation },
            )
            val messages = messengerInfo()
            // Finds missing barriers. It isn't part of what the layer checks normally.
            val synchronization = alloc<VkValidationFeaturesEXT> {
                sType = VK_STRUCTURE_TYPE_VALIDATION_FEATURES_EXT
                pNext = messages.ptr
                enabledValidationFeatureCount = 1u
                pEnabledValidationFeatures =
                    allocArray<VkValidationFeatureEnableEXTVar>(1).also {
                        it[0] = VK_VALIDATION_FEATURE_ENABLE_SYNCHRONIZATION_VALIDATION_EXT
                    }
            }
            val application = alloc<VkApplicationInfo> {
                sType = VK_STRUCTURE_TYPE_APPLICATION_INFO
                apiVersion = VK_API_VERSION_1_3
            }
            val info = alloc<VkInstanceCreateInfo> {
                sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO
                pApplicationInfo = application.ptr
                enabledExtensionCount = extensions.size.toUInt()
                ppEnabledExtensionNames = allocArrayOf(extensions.map { it.cstr.ptr })
                if (validation) {
                    pNext = synchronization.ptr
                    enabledLayerCount = 1u
                    ppEnabledLayerNames = allocArrayOf(VALIDATION_LAYER.cstr.ptr)
                }
            }
            val instance = alloc<VkInstanceVar>()
            val result = vkCreateInstance!!(info.ptr, null, instance.ptr)
            check(result != VK_ERROR_LAYER_NOT_PRESENT) { "Validation needs the Vulkan SDK to be installed" }
            checkVk(result, "vkCreateInstance")
            volkLoadInstanceOnly(instance.value)
            if (validation) {
                val messenger = alloc<VkDebugUtilsMessengerEXTVar>()
                checkVk(
                    vkCreateDebugUtilsMessengerEXT!!(instance.value, messages.ptr, null, messenger.ptr),
                    "vkCreateDebugUtilsMessengerEXT",
                )
                this@Instance.messenger = messenger.value
            }
            instance.value!!
        }
    }

    private fun MemScope.messengerInfo() = alloc<VkDebugUtilsMessengerCreateInfoEXT> {
        sType = VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT
        messageSeverity =
            VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT or VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT
        messageType = VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT or
            VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT
        pUserData = messageCount.ptr
        pfnUserCallback = staticCFunction { _, _, data, count ->
            println("Vulkan: ${data?.pointed?.pMessage?.toKString()}")
            count!!.reinterpret<IntVar>().pointed.value++
            VK_FALSE
        }
    }

    override fun close() {
        messenger?.let { vkDestroyDebugUtilsMessengerEXT!!(handle, it, null) }
        vkDestroyInstance!!(handle, null)
        finalMessageCount = messageCount.value
        isClosed = true
        nativeHeap.free(messageCount)
    }
}
