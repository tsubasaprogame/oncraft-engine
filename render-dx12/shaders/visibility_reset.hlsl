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
    uint indexCount;
    uint bodyCount;
    uint shipCount;
    uint bodyIndexCount;
    uint shipIndexCount;
    uint width;
    uint height;
    uint occlusionEnabled;
    uint latePass;
    uint rejectedCountOffset;
    uint earlyCountOffset;
    uint hiZMipCount;
    uint padding;
};

RWByteAddressBuffer commands : register(u1);
RWByteAddressBuffer lateDispatch : register(u3);

void resetDraw(uint offset, uint indices)
{
    commands.Store(offset, indices);
    commands.Store(offset + 4, 0);
    commands.Store(offset + 8, 0);
    commands.Store(offset + 12, 0);
    commands.Store(offset + 16, 0);
    commands.Store(offset + 20, 0);
    commands.Store(offset + 24, 0);
    commands.Store(offset + 28, 0);
}

[numthreads(1, 1, 1)]
void CSMain(uint3 dispatchId : SV_DispatchThreadID)
{
    if (dispatchId.x != 0) return;
    resetDraw(0, bodyIndexCount);
    resetDraw(32, shipIndexCount);
    resetDraw(128, bodyIndexCount);
    resetDraw(160, shipIndexCount);
    lateDispatch.Store(0, 0);
    lateDispatch.Store(4, 1);
    lateDispatch.Store(8, 1);
    lateDispatch.Store(32, 0);
    lateDispatch.Store(36, 1);
    lateDispatch.Store(40, 1);
    for (uint offset = 256; offset < 512; offset += 4) commands.Store(offset, 0);
}
