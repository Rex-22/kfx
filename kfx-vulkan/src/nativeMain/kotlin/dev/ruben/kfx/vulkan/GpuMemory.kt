package dev.ruben.kfx.vulkan

import dev.ruben.kfx.backend.MemoryKind
import dev.ruben.kfx.backend.OffsetAllocator
import io.technoirlab.volk.*
import kotlinx.cinterop.*

/** Blocks are divided in units of this many bytes. */
private const val UNIT = 256L
private const val BLOCK_SIZE = 64L * 1024 * 1024

/** Memory for one resource. It's [part] of [block], or has memory of its own without one. */
internal class Allocation(val memory: VkDeviceMemory, val offset: Long, val block: MemoryBlock?, val part: Int)

internal class MemoryBlock(val memory: VkDeviceMemory, val type: UInt, val isLinear: Boolean) {
    val allocator = OffsetAllocator((BLOCK_SIZE / UNIT).toInt())
}

/**
 * Takes large blocks from Vulkan, which only allows a few thousand allocations, and divides them. What is larger than half
 * a block has memory of its own, and so has everything that the CPU can access, because there is little of that.
 */
internal class GpuMemory(private val gpu: Gpu) {
    private val device = gpu.device
    private val blocks = mutableListOf<MemoryBlock>()

    private class Type(val flags: VkMemoryPropertyFlags)

    private val types: List<Type> = memScoped {
        val properties = alloc<VkPhysicalDeviceMemoryProperties>()
        vkGetPhysicalDeviceMemoryProperties!!(gpu.physical, properties.ptr)
        List(properties.memoryTypeCount.toInt()) { Type(properties.memoryTypes[it].propertyFlags) }
    }

    /** Buffers are [isLinear] and textures aren't. They never share a block, because some GPUs need space between them. */
    fun allocate(requirements: VkMemoryRequirements, kind: MemoryKind, isLinear: Boolean): Allocation {
        val type = chooseType(requirements.memoryTypeBits, kind)
        val size = requirements.size.toLong()
        if (kind != MemoryKind.Gpu || size > BLOCK_SIZE / 2) return Allocation(allocateMemory(size, type), 0, null, 0)
        // Offsets are multiples of the unit. More than that needs some space to move the start.
        val alignment = maxOf(requirements.alignment.toLong(), UNIT)
        val units = ((size + UNIT - 1) / UNIT + (alignment / UNIT - 1)).toInt()
        for (block in blocks) {
            if (block.type == type && block.isLinear == isLinear) place(block, units, alignment)?.let { return it }
        }
        val block = MemoryBlock(allocateMemory(BLOCK_SIZE, type), type, isLinear)
        blocks += block
        return place(block, units, alignment)!!
    }

    private fun place(block: MemoryBlock, units: Int, alignment: Long): Allocation? {
        val part = block.allocator.allocate(units)
        if (part == OffsetAllocator.NONE) return null
        val start = block.allocator.offset(part) * UNIT
        return Allocation(block.memory, (start + alignment - 1) / alignment * alignment, block, part)
    }

    fun free(allocation: Allocation) {
        val block = allocation.block ?: return vkFreeMemory!!(device, allocation.memory, null)
        block.allocator.release(allocation.part)
        // Keeps the last one of its kind, so that a single resource that comes and goes doesn't always make a new block.
        val isSpare = blocks.any { it !== block && it.type == block.type && it.isLinear == block.isLinear }
        if (block.allocator.isEmpty && isSpare) {
            blocks -= block
            vkFreeMemory!!(device, block.memory, null)
        }
    }

    fun close() {
        for (block in blocks) vkFreeMemory!!(device, block.memory, null)
    }

    private fun chooseType(allowed: UInt, kind: MemoryKind): UInt {
        val visible = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT or VK_MEMORY_PROPERTY_HOST_COHERENT_BIT
        // In order of preference.
        val local = VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT
        val wanted = when (kind) {
            MemoryKind.Gpu -> listOf(local, 0u)
            // The GPU reads it directly, which is faster if it's its own memory.
            MemoryKind.Upload -> listOf(visible or local, visible)
            MemoryKind.Staging -> listOf(visible)
            // Reading is very slow for the CPU without a cache.
            MemoryKind.Readback -> listOf(visible or VK_MEMORY_PROPERTY_HOST_CACHED_BIT, visible)
        }
        for (flags in wanted) {
            val fitting = types.indices.filter { allowed and (1u shl it) != 0u && types[it].flags and flags == flags }
            // The CPU writes faster to its own memory, and there can be little of what both share.
            val best = fitting.firstOrNull { kind != MemoryKind.Staging || types[it].flags and local == 0u }
            (best ?: fitting.firstOrNull())?.let { return it.toUInt() }
        }
        error("The GPU has no memory for $kind")
    }

    private fun allocateMemory(size: Long, type: UInt): VkDeviceMemory = memScoped {
        val info = alloc<VkMemoryAllocateInfo> {
            sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO
            allocationSize = size.toULong()
            memoryTypeIndex = type
        }
        val memory = alloc<VkDeviceMemoryVar>()
        val result = vkAllocateMemory!!(device, info.ptr, null, memory.ptr)
        check(result != VK_ERROR_OUT_OF_DEVICE_MEMORY) { "The GPU has no room for another $size bytes" }
        checkVk(result, "vkAllocateMemory")
        memory.value!!
    }
}
