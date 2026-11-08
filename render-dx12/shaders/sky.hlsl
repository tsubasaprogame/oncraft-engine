cbuffer SkyConstants : register(b0)
{
    row_major float4x4 inverseViewProjection;
    float brightness;
    float saturation;
    float timeSeconds;
    float2 nebulaEnabled;
    float2 padding;
};

Texture2D<float4> panorama : register(t0);
Texture2D<float4> nebula0 : register(t1);
Texture2D<float4> nebula1 : register(t2);
SamplerState linearSampler : register(s0);

static const float PI = 3.141592653589793;
static const float TAU = 6.283185307179586;

struct VertexOutput
{
    float4 position : SV_POSITION;
    float2 ndc : TEXCOORD0;
};

VertexOutput VSMain(uint vertexId : SV_VertexID)
{
    float2 corner = float2((vertexId << 1) & 2, vertexId & 2);
    VertexOutput output;
    output.ndc = corner * 2.0 - 1.0;
    output.position = float4(output.ndc, 1.0, 1.0);
    return output;
}

float3 rotateY(float3 value, float angle)
{
    float c = cos(angle);
    float s = sin(angle);
    return float3(c * value.x + s * value.z, value.y, -s * value.x + c * value.z);
}

float4 nebulaLayer(
    Texture2D<float4> layer,
    float3 direction,
    float3 center,
    float angularSize,
    float rotation,
    float opacity)
{
    float3 normal = normalize(center);
    float3 right = normalize(cross(float3(0.0, 1.0, 0.0), normal));
    float3 up = normalize(cross(normal, right));
    float facing = dot(direction, normal);
    if (facing <= 0.01) return float4(0.0, 0.0, 0.0, 0.0);
    float2 projected = float2(dot(direction, right), dot(direction, up)) / facing;
    float c = cos(rotation);
    float s = sin(rotation);
    projected = float2(c * projected.x - s * projected.y, s * projected.x + c * projected.y);
    float2 uv = projected / angularSize + 0.5;
    if (any(uv < 0.0) || any(uv > 1.0)) return float4(0.0, 0.0, 0.0, 0.0);
    float4 nebula = layer.Sample(linearSampler, uv);
    float edgeFade = 1.0 - smoothstep(0.30, 0.50, length(uv - 0.5));
    nebula.a *= edgeFade * opacity;
    return float4(nebula.rgb * nebula.a, nebula.a);
}

float3 over(float3 background, float4 layer)
{
    return background * (1.0 - layer.a) + layer.rgb;
}

float4 PSMain(VertexOutput input) : SV_TARGET
{
    float4 nearPoint = mul(float4(input.ndc, 0.0, 1.0), inverseViewProjection);
    float4 farPoint = mul(float4(input.ndc, 1.0, 1.0), inverseViewProjection);
    float3 direction = normalize(farPoint.xyz / farPoint.w - nearPoint.xyz / nearPoint.w);
    direction = rotateY(direction, -timeSeconds * TAU / 2400.0);
    float2 uv = float2(
        atan2(direction.z, direction.x) / (2.0 * PI) + 0.5,
        0.5 - asin(clamp(direction.y, -1.0, 1.0)) / PI);
    float2 uvDx = ddx(uv);
    float2 uvDy = ddy(uv);
    uvDx.x = frac(uvDx.x + 0.5) - 0.5;
    uvDy.x = frac(uvDy.x + 0.5) - 0.5;
    float3 color = panorama.SampleGrad(linearSampler, uv, uvDx, uvDy).rgb;
    float4 cyan = nebulaLayer(
        nebula0, direction, float3(0.15, 0.05, -1.0), 0.85,
        timeSeconds * TAU / 720.0, 0.12) * nebulaEnabled.x;
    float4 violet = nebulaLayer(
        nebula1, direction, float3(-0.70, 0.25, 0.65), 1.05,
        -timeSeconds * TAU / 1080.0, 0.10) * nebulaEnabled.y;
    color = over(over(color, cyan), violet);
    float luminance = dot(color, float3(0.2126, 0.7152, 0.0722));
    return float4((luminance + (color - luminance) * saturation) * brightness, 1.0);
}
