struct Camera {
    float4x4 viewProjection;
    float2 offset;
};

struct Sprite {
    float2 position;
    float2 size;
    float4 color;
};

struct Scene {
    Camera camera;
    StructuredBuffer<Sprite> sprites;
    Texture2D atlas;
    SamplerState atlasSampler;
};

ParameterBlock<Scene> scene;

struct Varyings {
    float4 position : SV_Position;
    float2 uv : UV;
    float4 color : COLOR;
};

[shader("vertex")]
Varyings vertexMain(uint vertex : VERTEX_INDEX, uint instance : INSTANCE_INDEX) {
    static const float2 corners[6] = { {0, 0}, {1, 0}, {0, 1}, {0, 1}, {1, 0}, {1, 1} };
    Sprite sprite = scene.sprites[instance];
    float2 corner = corners[vertex];
    float2 position = sprite.position + scene.camera.offset + corner * sprite.size;
    Varyings result;
    result.position = mul(scene.camera.viewProjection, float4(position, 0, 1));
    // The first row of a texture is at the top.
    result.uv = float2(corner.x, 1 - corner.y);
    result.color = sprite.color;
    return result;
}

[shader("fragment")]
float4 fragmentMain(Varyings input) : SV_Target {
    return input.color * scene.atlas.Sample(scene.atlasSampler, input.uv);
}
