cbuffer HiZConstants : register(b0)
{
    uint width;
    uint height;
    uint sourceMip;
    uint destinationMip;
    uint4 padding[15];
};

RWTexture2D<float> source : register(u0);
RWTexture2D<float> destination : register(u1);

[numthreads(8, 8, 1)]
void CSMain(uint3 dispatchId : SV_DispatchThreadID)
{
    if (dispatchId.x >= width || dispatchId.y >= height) return;
    uint sourceWidth;
    uint sourceHeight;
    source.GetDimensions(sourceWidth, sourceHeight);
    float farthest = 1.0;
    [unroll] for (uint y = 0; y < 3; ++y)
    {
        [unroll] for (uint x = 0; x < 3; ++x)
        {
            const uint2 coordinate = min(dispatchId.xy * 2 + uint2(x, y), uint2(sourceWidth - 1, sourceHeight - 1));
            farthest = min(farthest, source.Load(int3(coordinate, 0)));
        }
    }
    destination[dispatchId.xy] = farthest;
}
