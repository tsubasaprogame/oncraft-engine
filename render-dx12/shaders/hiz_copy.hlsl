cbuffer HiZConstants : register(b0)
{
    uint width;
    uint height;
    uint sourceMip;
    uint destinationMip;
    uint4 padding[15];
};

Texture2D<float> source : register(t0);
RWTexture2D<float> destination : register(u0);

[numthreads(8, 8, 1)]
void CSMain(uint3 dispatchId : SV_DispatchThreadID)
{
    if (dispatchId.x >= width || dispatchId.y >= height) return;
    destination[dispatchId.xy] = source.Load(int3(dispatchId.xy, 0));
}
