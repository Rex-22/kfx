static const float2 positions[3] = { float2(0, 0.6), float2(0.6, -0.6), float2(-0.6, -0.6) };
static const float3 colors[3] = { float3(1, 0, 0), float3(0, 1, 0), float3(0, 0, 1) };

struct Varyings {
    float4 position : SV_Position;
    float3 color : COLOR;
};

[shader("vertex")]
Varyings vertexMain(uint index : VERTEX_INDEX) {
    Varyings result;
    result.position = float4(positions[index], 0, 1);
    result.color = colors[index];
    return result;
}

[shader("fragment")]
float4 fragmentMain(Varyings input) : SV_Target {
    return float4(input.color, 1);
}
