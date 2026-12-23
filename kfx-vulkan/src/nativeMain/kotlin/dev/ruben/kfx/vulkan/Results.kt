package dev.ruben.kfx.vulkan

import dev.ruben.kfx.DeviceLostException
import io.technoirlab.volk.VK_ERROR_DEVICE_LOST
import io.technoirlab.volk.VK_SUCCESS
import io.technoirlab.volk.VkResult

/** Throws if [result] is an error. Results above zero are not. */
internal fun checkVk(result: VkResult, function: String) {
    if (result < VK_SUCCESS) fail(result, function)
}

private fun fail(result: VkResult, function: String): Nothing =
    if (result == VK_ERROR_DEVICE_LOST) throw DeviceLostException() else error("$function failed with VkResult $result")
