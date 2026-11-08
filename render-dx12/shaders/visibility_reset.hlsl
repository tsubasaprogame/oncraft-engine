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

RWByteAddressBuffer commands : register(u1);

[numthreads(1, 1, 1)]
void CSMain(uint3 dispatchId : SV_DispatchThreadID)
{
    if (dispatchId.x != 0) return;
    commands.Store(0, bodyIndexCount);
    commands.Store(4, 0);
    commands.Store(8, 0);
    commands.Store(12, 0);
    commands.Store(16, 0);
    commands.Store(20, 0);
    commands.Store(24, 0);
    commands.Store(28, 0);
    commands.Store(32, shipIndexCount);
    commands.Store(36, 0);
    commands.Store(40, 0);
    commands.Store(44, 0);
    commands.Store(48, 0);
    commands.Store(52, 0);
    commands.Store(56, 0);
    commands.Store(60, 0);
    for (uint offset = 256; offset < 512; offset += 4)
    {
        commands.Store(offset, 0);
    }
}
