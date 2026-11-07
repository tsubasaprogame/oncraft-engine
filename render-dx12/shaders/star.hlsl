cbuffer StarConstants : register(b0)
{
    row_major float4x4 viewProjection;
    float viewportWidth;
    float viewportHeight;
    float glow;
    float padding;
};

struct VertexInput
{
    float3 position : POSITION;
    float3 color : COLOR0;
    float size : TEXCOORD0;
};

struct VertexOutput
{
    float4 position : SV_POSITION;
    float3 color : COLOR0;
    float size : TEXCOORD0;
};

struct GeometryOutput
{
    float4 position : SV_POSITION;
    float3 color : COLOR0;
    float2 uv : TEXCOORD0;
};

VertexOutput VSMain(VertexInput input)
{
    VertexOutput output;
    output.position = mul(float4(input.position, 1.0), viewProjection);
    output.color = input.color;
    output.size = max(input.size, 4.0);
    return output;
}

[maxvertexcount(4)]
void GSMain(point VertexOutput input[1], inout TriangleStream<GeometryOutput> stream)
{
    float4 center = input[0].position;
    float size = input[0].size;
    float2 signs[4] = {
        float2(-1.0, -1.0), float2(1.0, -1.0),
        float2(-1.0, 1.0), float2(1.0, 1.0)
    };
    [unroll]
    for (int index = 0; index < 4; ++index)
    {
        GeometryOutput output;
        output.position = center;
        float2 offset = signs[index] * size * 0.5;
        output.position.xy += float2(
            offset.x * 2.0 / viewportWidth,
            -offset.y * 2.0 / viewportHeight) * center.w;
        output.color = input[0].color;
        output.uv = signs[index] * 0.5 + 0.5;
        stream.Append(output);
    }
    stream.RestartStrip();
}

float4 PSMain(GeometryOutput input) : SV_TARGET
{
    float radius = length(input.uv - 0.5) * 2.0;
    if (radius > 1.0) discard;
    float core = 1.0 - smoothstep(0.0, 1.0, radius);
    float halo = pow(core, 1.0 + 3.0 * (1.0 - glow));
    return float4(input.color * halo, halo);
}
