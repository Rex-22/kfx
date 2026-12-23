package dev.ruben.kfx.vulkan

import dev.ruben.kfx.Blend
import dev.ruben.kfx.Format
import dev.ruben.kfx.RenderShader
import io.technoirlab.volk.*
import kotlinx.cinterop.*
import platform.posix.memcpy

internal fun createPipelineLayout(device: VkDevice, sets: List<VkDescriptorSetLayout>): VkPipelineLayout = memScoped {
    val info = alloc<VkPipelineLayoutCreateInfo> {
        sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO
        setLayoutCount = sets.size.toUInt()
        pSetLayouts = allocArrayOf(sets)
    }
    val layout = alloc<VkPipelineLayoutVar>()
    checkVk(vkCreatePipelineLayout!!(device, info.ptr, null, layout.ptr), "vkCreatePipelineLayout")
    layout.value!!
}

internal fun createRenderPipeline(
    device: VkDevice,
    layout: VkPipelineLayout,
    shader: RenderShader,
    color: Format,
    blend: Blend?,
): VkPipeline = memScoped {
    val module = createShaderModule(device, shader.spirv)
    try {
        val stages = allocArray<VkPipelineShaderStageCreateInfo>(2)
        stages[0].set(VK_SHADER_STAGE_VERTEX_BIT, module, shader.vertexEntry.cstr.ptr)
        stages[1].set(VK_SHADER_STAGE_FRAGMENT_BIT, module, shader.fragmentEntry.cstr.ptr)
        val dynamicStates = allocArray<VkDynamicStateVar>(2)
        dynamicStates[0] = VK_DYNAMIC_STATE_VIEWPORT
        dynamicStates[1] = VK_DYNAMIC_STATE_SCISSOR
        val colorFormat = alloc<VkFormatVar> { value = color.toVk() }
        val rendering = alloc<VkPipelineRenderingCreateInfo> {
            sType = VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO
            colorAttachmentCount = 1u
            pColorAttachmentFormats = colorFormat.ptr
        }
        val info = alloc<VkGraphicsPipelineCreateInfo> {
            sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO
            pNext = rendering.ptr
            stageCount = 2u
            pStages = stages
            this.layout = layout
            pVertexInputState = alloc<VkPipelineVertexInputStateCreateInfo> {
                sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO
            }.ptr
            pInputAssemblyState = alloc<VkPipelineInputAssemblyStateCreateInfo> {
                sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO
                topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST
            }.ptr
            pViewportState = alloc<VkPipelineViewportStateCreateInfo> {
                sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO
                viewportCount = 1u
                scissorCount = 1u
            }.ptr
            pRasterizationState = alloc<VkPipelineRasterizationStateCreateInfo> {
                sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO
                polygonMode = VK_POLYGON_MODE_FILL
                cullMode = VK_CULL_MODE_NONE
                lineWidth = 1f
            }.ptr
            pMultisampleState = alloc<VkPipelineMultisampleStateCreateInfo> {
                sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO
                rasterizationSamples = VK_SAMPLE_COUNT_1_BIT
            }.ptr
            pColorBlendState = alloc<VkPipelineColorBlendStateCreateInfo> {
                sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO
                attachmentCount = 1u
                pAttachments = alloc<VkPipelineColorBlendAttachmentState> {
                    colorWriteMask = VK_COLOR_COMPONENT_R_BIT or VK_COLOR_COMPONENT_G_BIT or
                        VK_COLOR_COMPONENT_B_BIT or VK_COLOR_COMPONENT_A_BIT
                    if (blend != null) {
                        blendEnable = VK_TRUE
                        srcColorBlendFactor = when (blend) {
                            Blend.Alpha -> VK_BLEND_FACTOR_SRC_ALPHA
                            Blend.PremultipliedAlpha -> VK_BLEND_FACTOR_ONE
                        }
                        dstColorBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA
                        srcAlphaBlendFactor = VK_BLEND_FACTOR_ONE
                        dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA
                    }
                }.ptr
            }.ptr
            pDynamicState = alloc<VkPipelineDynamicStateCreateInfo> {
                sType = VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO
                dynamicStateCount = 2u
                pDynamicStates = dynamicStates
            }.ptr
        }
        val pipeline = alloc<VkPipelineVar>()
        checkVk(
            vkCreateGraphicsPipelines!!(device, null, 1u, info.ptr, null, pipeline.ptr),
            "vkCreateGraphicsPipelines for ${shader.name}",
        )
        pipeline.value!!
    } finally {
        vkDestroyShaderModule!!(device, module, null)
    }
}

private fun VkPipelineShaderStageCreateInfo.set(
    stage: VkShaderStageFlagBits,
    module: VkShaderModule,
    entry: CPointer<ByteVar>,
) {
    sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO
    this.stage = stage
    this.module = module
    pName = entry
}

private fun createShaderModule(device: VkDevice, spirv: ByteArray): VkShaderModule = memScoped {
    // Vulkan reads it as numbers, so it has to be aligned as those.
    val code = allocArray<UIntVar>(spirv.size / 4)
    spirv.usePinned { memcpy(code, it.addressOf(0), spirv.size.convert()) }
    val info = alloc<VkShaderModuleCreateInfo> {
        sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO
        codeSize = spirv.size.convert()
        pCode = code
    }
    val module = alloc<VkShaderModuleVar>()
    checkVk(vkCreateShaderModule!!(device, info.ptr, null, module.ptr), "vkCreateShaderModule")
    module.value!!
}
