cbuffer VisibilityConstants : register(b0)
{
    row_major float4x4 viewProjection;
    float4 frustumPlanes[6];
    float3 eye;
    float maximumDistance;
    float3 forward;
    float projectionScaleY;
    uint objectCount;
    uint capacity;
    uint commandOffset;
    uint bodyIndexCount;
    uint bodyLod1IndexCount;
    uint bodyImpostorIndexCount;
    uint shipIndexCount;
    uint shipLod1IndexCount;
    uint shipImpostorIndexCount;
    uint width;
    uint height;
    uint occlusionEnabled;
    uint latePass;
    uint rejectedCountOffset;
    uint hiZMipCount;
    uint lodEnabled;
};

struct InstanceData
{
    row_major float4x4 world;
    float3 normal0;
    float normalPad0;
    float3 normal1;
    float normalPad1;
    float3 normal2;
    float normalPad2;
    float3 color;
    float colorPad;
};

struct GpuObject
{
    InstanceData instance;
    float4 centerRadius;
    uint4 metadata;
};

StructuredBuffer<GpuObject> objects : register(t0);
Texture2D<float> hiZ : register(t1);
SamplerState hiZSampler : register(s0);
RWStructuredBuffer<InstanceData> visibleLod0 : register(u0);
RWByteAddressBuffer commands : register(u1);
RWStructuredBuffer<GpuObject> rejected : register(u2);
RWByteAddressBuffer lateDispatch : register(u3);
RWStructuredBuffer<InstanceData> visibleLod1 : register(u4);
RWStructuredBuffer<InstanceData> visibleImpostor : register(u5);
RWStructuredBuffer<uint> lodHistory : register(u6);

uint selectRepresentation(float pixels, uint previous)
{
    if (previous == 0)
    {
        if (pixels < 32.0) return 2;
        if (pixels < 160.0) return 1;
        return 0;
    }
    if (previous == 1)
    {
        if (pixels > 180.0) return 0;
        if (pixels < 32.0) return 2;
        return 1;
    }
    if (pixels > 180.0) return 0;
    if (pixels > 40.0) return 1;
    return 2;
}

bool occludedByHiZ(float3 center, float radius)
{
    if (occlusionEnabled == 0) return false;
    const float4 clip = mul(float4(center, 1.0), viewProjection);
    if (clip.w <= 0.001) return false;
    const float4 nearestClip = mul(float4(center - forward * radius, 1.0), viewProjection);
    if (nearestClip.w <= 0.001) return false;
    const float nearestDepth = nearestClip.z / nearestClip.w;
    const float2 ndc = clip.xy / clip.w;
    const float radiusNdcY = radius * projectionScaleY / clip.w;
    const float radiusNdcX = radiusNdcY * height / max(width, 1);
    const float radiusPixels = radiusNdcY * height * 0.5;
    const uint mip = min((uint)ceil(log2(max(radiusPixels * 2.0, 1.0))), hiZMipCount - 1);
    const float2 centerUv = float2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
    const float2 extent = float2(radiusNdcX * 0.5, radiusNdcY * 0.5);
    float farthest = 1.0;
    [unroll] for (uint sampleIndex = 0; sampleIndex < 5; ++sampleIndex)
    {
        float2 offset = 0.0;
        if (sampleIndex == 1) offset = float2(-extent.x, -extent.y);
        if (sampleIndex == 2) offset = float2(extent.x, -extent.y);
        if (sampleIndex == 3) offset = float2(-extent.x, extent.y);
        if (sampleIndex == 4) offset = extent;
        const float2 uv = clamp(centerUv + offset, 0.0, 1.0);
        farthest = min(farthest, hiZ.SampleLevel(hiZSampler, uv, mip));
    }
    return nearestDepth < farthest - 0.000001;
}

[numthreads(64, 1, 1)]
void CSMain(uint3 dispatchId : SV_DispatchThreadID)
{
    const uint index = dispatchId.x;
    const uint batchIndex = rejectedCountOffset == 496 ? 0 : 1;
    const uint rejectedCount = commands.Load(rejectedCountOffset);
    if (latePass != 0 && index >= rejectedCount) return;
    if (latePass == 0 && index >= objectCount) return;

    if (latePass == 0) commands.InterlockedAdd(480 + batchIndex * 4, 1);
    GpuObject object;
    if (latePass != 0) object = rejected[index];
    else object = objects[index];
    const float3 center = object.centerRadius.xyz;
    const float radius = object.centerRadius.w;
    const float nearestDistance = max(length(eye - center) - radius, 0.0);
    if (nearestDistance > maximumDistance)
    {
        if (latePass == 0) commands.InterlockedAdd(392 + batchIndex * 4, 1);
        return;
    }
    for (uint planeIndex = 0; planeIndex < 6; ++planeIndex)
    {
        if (dot(frustumPlanes[planeIndex].xyz, center) + frustumPlanes[planeIndex].w < -radius)
        {
            if (latePass == 0) commands.InterlockedAdd(384 + batchIndex * 4, 1);
            return;
        }
    }

    uint representation = object.metadata.z;
    if (latePass == 0)
    {
        representation = 0;
        if (lodEnabled != 0)
        {
            const float4 clip = mul(float4(center, 1.0), viewProjection);
            const float pixels = 2.0 * radius * projectionScaleY * height
                / (2.0 * max(clip.w, 0.001));
            const uint historyIndex = object.metadata.y % capacity;
            const uint previous = lodEnabled == 2 ? lodHistory[historyIndex] : 0;
            representation = selectRepresentation(pixels, previous);
            lodHistory[historyIndex] = representation;
        }
        object.metadata.z = representation;
    }

    if (occludedByHiZ(center, radius))
    {
        if (latePass == 0)
        {
            uint rejectedIndex;
            commands.InterlockedAdd(rejectedCountOffset, 1, rejectedIndex);
            if (rejectedIndex < capacity)
            {
                rejected[rejectedIndex] = object;
                if (rejectedIndex % 64 == 0) lateDispatch.InterlockedAdd(batchIndex * 32, 1);
            }
            commands.InterlockedAdd(400 + batchIndex * 4, 1);
        }
        return;
    }

    uint outputIndex;
    const uint outputCommand = commandOffset + representation * 32;
    commands.InterlockedAdd(outputCommand + 4, 1, outputIndex);
    if (outputIndex < capacity)
    {
        if (representation == 0) visibleLod0[outputIndex] = object.instance;
        else if (representation == 1) visibleLod1[outputIndex] = object.instance;
        else visibleImpostor[outputIndex] = object.instance;
        if (latePass != 0) commands.InterlockedAdd(408 + batchIndex * 4, 1);
    }
}
