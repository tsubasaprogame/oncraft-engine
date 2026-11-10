Texture2D<float4> overlayTexture : register(t0);
SamplerState overlaySampler : register(s0);

struct VertexOutput
{
    float4 position : SV_POSITION;
    float2 uv : TEXCOORD0;
};

VertexOutput VSMain(uint vertexId : SV_VertexID)
{
    float2 corner = float2((vertexId << 1) & 2, vertexId & 2);
    float2 ndc = corner * 2.0 - 1.0;
    VertexOutput output;
    output.position = float4(ndc, 0.0, 1.0);
    output.uv = float2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
    return output;
}

float4 PSMain(VertexOutput input) : SV_TARGET
{
    float4 bgra = overlayTexture.Sample(overlaySampler, input.uv);
    return float4(bgra.b, bgra.g, bgra.r, bgra.a);
}
