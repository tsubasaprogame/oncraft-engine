cbuffer VisibilityConstants : register(b0)
{
    row_major float4x4 viewProjection;
    float4 frustumPlanes[6];
    float3 eye;
    float maximumDistance;
    uint objectCount;
    uint capacity;
    uint commandOffset;
    uint indexCount;
    uint bodyCount;
    uint shipCount;
    uint bodyIndexCount;
    uint shipIndexCount;
    uint4 padding[3];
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
RWStructuredBuffer<InstanceData> visible : register(u0);
RWByteAddressBuffer commands : register(u1);

[numthreads(64, 1, 1)]
void CSMain(uint3 dispatchId : SV_DispatchThreadID)
{
    const uint index = dispatchId.x;
    if (index >= objectCount) return;

    const uint batchIndex = commandOffset == 0 ? 0 : 1;
    const uint candidateCounter = 256 + batchIndex * 4;
    commands.InterlockedAdd(candidateCounter, 1);

    const GpuObject object = objects[index];
    const float3 center = object.centerRadius.xyz;
    const float radius = object.centerRadius.w;
    const float nearestDistance = max(length(eye - center) - radius, 0.0);
    if (nearestDistance > maximumDistance)
    {
        commands.InterlockedAdd(272 + batchIndex * 4, 1);
        return;
    }

    for (uint planeIndex = 0; planeIndex < 6; ++planeIndex)
    {
        if (dot(frustumPlanes[planeIndex].xyz, center) + frustumPlanes[planeIndex].w < -radius)
        {
            commands.InterlockedAdd(264 + batchIndex * 4, 1);
            return;
        }
    }

    uint outputIndex;
    commands.InterlockedAdd(commandOffset + 4, 1, outputIndex);
    if (outputIndex < capacity)
    {
        visible[outputIndex] = object.instance;
    }
}
