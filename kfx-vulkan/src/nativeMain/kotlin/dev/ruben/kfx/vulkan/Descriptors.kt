package dev.ruben.kfx.vulkan

import dev.ruben.kfx.BindGroupLayout
import dev.ruben.kfx.ResourceKind
import dev.ruben.kfx.vulkan.playback.KfxGroup
import io.technoirlab.volk.*
import kotlinx.cinterop.*

private const val SETS_PER_POOL = 256u

/** Makes descriptor sets. A set never changes: the place of its uniform data is given when it's bound. */
internal class Descriptors(private val device: VkDevice) {
    private val layouts = HashMap<BindGroupLayout, VkDescriptorSetLayout>()
    private val pools = mutableListOf<VkDescriptorPool>()

    fun layout(layout: BindGroupLayout): VkDescriptorSetLayout = layouts.getOrPut(layout) {
        memScoped {
            val count = layout.entries.size + if (layout.uniformSize > 0) 1 else 0
            val bindings = allocArray<VkDescriptorSetLayoutBinding>(maxOf(count, 1))
            for ((i, entry) in layout.entries.withIndex()) bindings[i].set(entry.binding, entry.kind.toVk())
            if (layout.uniformSize > 0) bindings[count - 1].set(0, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC)
            val info = alloc<VkDescriptorSetLayoutCreateInfo> {
                sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO
                bindingCount = count.toUInt()
                pBindings = bindings
            }
            val result = alloc<VkDescriptorSetLayoutVar>()
            checkVk(vkCreateDescriptorSetLayout!!(device, info.ptr, null, result.ptr), "vkCreateDescriptorSetLayout")
            result.value!!
        }
    }

    private fun VkDescriptorSetLayoutBinding.set(binding: Int, type: VkDescriptorType) {
        this.binding = binding.toUInt()
        descriptorType = type
        descriptorCount = 1u
        stageFlags = VK_SHADER_STAGE_VERTEX_BIT or VK_SHADER_STAGE_FRAGMENT_BIT
    }

    private fun ResourceKind.toVk(): VkDescriptorType = when (this) {
        ResourceKind.StorageBuffer -> VK_DESCRIPTOR_TYPE_STORAGE_BUFFER
        ResourceKind.Texture -> VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE
        ResourceKind.Sampler -> VK_DESCRIPTOR_TYPE_SAMPLER
    }

    /** The result is in C memory, for the playback. [write] sets the resource for the entry at an index. */
    fun create(
        layout: BindGroupLayout,
        uniforms: VkBuffer,
        write: (Int, VkDescriptorBufferInfo, VkDescriptorImageInfo) -> Unit,
    ): KfxGroup = memScoped {
        val (set, pool) = allocate(layout(layout))
        val count = layout.entries.size + if (layout.uniformSize > 0) 1 else 0
        val writes = allocArray<VkWriteDescriptorSet>(maxOf(count, 1))
        for (i in 0 until count) {
            val buffer = alloc<VkDescriptorBufferInfo>()
            val image = alloc<VkDescriptorImageInfo>()
            val entry = layout.entries.getOrNull(i)
            if (entry != null) {
                write(i, buffer, image)
            } else {
                buffer.buffer = uniforms
                buffer.range = layout.uniformSize.toULong()
            }
            writes[i].apply {
                sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET
                dstSet = set
                dstBinding = (entry?.binding ?: 0).toUInt()
                descriptorCount = 1u
                descriptorType = entry?.kind?.toVk() ?: VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC
                pBufferInfo = buffer.ptr
                pImageInfo = image.ptr
            }
        }
        vkUpdateDescriptorSets!!(device, count.toUInt(), writes, 0u, null)
        nativeHeap.alloc<KfxGroup> {
            this.set = set
            this.pool = pool
            uniformCount = if (layout.uniformSize > 0) 1u else 0u
        }
    }

    fun free(group: KfxGroup) {
        memScoped {
            val set = alloc<VkDescriptorSetVar> { value = group.set!!.reinterpret() }
            checkVk(vkFreeDescriptorSets!!(device, group.pool!!.reinterpret(), 1u, set.ptr), "vkFreeDescriptorSets")
        }
        nativeHeap.free(group)
    }

    private fun MemScope.allocate(layout: VkDescriptorSetLayout): Pair<VkDescriptorSet, VkDescriptorPool> {
        val info = alloc<VkDescriptorSetAllocateInfo> {
            sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO
            descriptorSetCount = 1u
            pSetLayouts = alloc<VkDescriptorSetLayoutVar> { value = layout }.ptr
        }
        val set = alloc<VkDescriptorSetVar>()
        // The newest has the most room.
        for (pool in pools.asReversed()) {
            info.descriptorPool = pool
            val result = vkAllocateDescriptorSets!!(device, info.ptr, set.ptr)
            if (result == VK_SUCCESS) return set.value!! to pool
            if (result != VK_ERROR_OUT_OF_POOL_MEMORY && result != VK_ERROR_FRAGMENTED_POOL) {
                checkVk(result, "vkAllocateDescriptorSets")
            }
        }
        val pool = createPool().also { pools += it }
        info.descriptorPool = pool
        checkVk(vkAllocateDescriptorSets!!(device, info.ptr, set.ptr), "vkAllocateDescriptorSets")
        return set.value!! to pool
    }

    private fun createPool(): VkDescriptorPool = memScoped {
        val types = listOf(
            VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
            VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, VK_DESCRIPTOR_TYPE_SAMPLER,
        )
        val sizes = allocArray<VkDescriptorPoolSize>(types.size)
        for ((i, type) in types.withIndex()) {
            sizes[i].type = type
            // A guess at what a set has. Another pool is made when any of them runs out.
            sizes[i].descriptorCount = if (type == VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE) SETS_PER_POOL * 4u else SETS_PER_POOL
        }
        val info = alloc<VkDescriptorPoolCreateInfo> {
            sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO
            flags = VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT
            maxSets = SETS_PER_POOL
            poolSizeCount = types.size.toUInt()
            pPoolSizes = sizes
        }
        val pool = alloc<VkDescriptorPoolVar>()
        checkVk(vkCreateDescriptorPool!!(device, info.ptr, null, pool.ptr), "vkCreateDescriptorPool")
        pool.value!!
    }

    fun close() {
        for (pool in pools) vkDestroyDescriptorPool!!(device, pool, null)
        for (layout in layouts.values) vkDestroyDescriptorSetLayout!!(device, layout, null)
    }
}
