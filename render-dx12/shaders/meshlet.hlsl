cbuffer SceneConstants : register(b0)
{
    row_major float4x4 viewProjection;
    float3 lightDirection;
    float scenePadding;
    float3 cameraRight;
    float cameraRightPadding;
    float3 cameraUp;
    float cameraUpPadding;
};

cbuffer MeshletConstants : register(b1)
{
    float4 frustumPlanes[6];
    float3 eye;
    float projectionScaleY;
    float3 forward;
    float padding0;
    uint width;
    uint height;
    uint lodEnabled;
    uint occlusionEnabled;
    uint latePass;
    uint hiZMipCount;
    uint historyValid;
    uint padding1;
    uint4 firstMeshletsPacked;
    uint4 meshletCountsPacked;
};

struct MeshVertex
{
    float3 position;
    float3 normal;
};

struct GpuMeshlet
{
    float3 center;
    float radius;
    float3 coneApex;
    float coneCutoff;
    float3 coneAxis;
    uint vertexOffset;
    uint triangleOffset;
    uint vertexCount;
    uint triangleCount;
    uint representation;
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

struct MeshletSelection
{
    uint representation;
    uint rejectedCount;
    uint2 padding;
};

struct GroupCounters
{
    uint tested;
    uint drawn;
    uint triangles;
    uint occluded;
    uint representation;
    uint3 padding;
};

struct MeshletPayload
{
    uint count;
    uint ids[64];
};

struct VertexOutput
{
    float4 position : SV_POSITION;
    float2 uv : TEXCOORD0;
    nointerpolation uint representation : TEXCOORD1;
    float3 normal : NORMAL;
    float3 color : COLOR0;
};

StructuredBuffer<MeshVertex> sourceVertices : register(t0);
StructuredBuffer<GpuMeshlet> meshlets : register(t1);
StructuredBuffer<uint> vertexRemap : register(t2);
StructuredBuffer<uint> localTriangles : register(t3);
StructuredBuffer<InstanceData> instances : register(t4);
Texture2D<float> hiZ : register(t5);
SamplerState hiZSampler : register(s0);
RWStructuredBuffer<GroupCounters> groupCounters : register(u0);
RWStructuredBuffer<MeshletSelection> selection : register(u1);
RWStructuredBuffer<uint> lodHistory : register(u2);
RWStructuredBuffer<uint> rejected : register(u3);

groupshared MeshletPayload sharedPayload;
groupshared uint visibleTriangles;
groupshared uint visibleOccluded;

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

[numthreads(1, 1, 1)]
void CSMain()
{
    const InstanceData instance = instances[0];
    const float3 center = instance.world[3].xyz;
    const float radius = length(instance.world[0].xyz);
    const float4 clip = mul(float4(center, 1.0), viewProjection);
    const float pixels = radius * projectionScaleY * height / max(clip.w, 0.001);
    const uint previous = historyValid != 0 ? lodHistory[0] : 0;
    const uint representation = lodEnabled != 0 ? selectRepresentation(pixels, previous) : 0;
    selection[0].representation = representation;
    selection[0].rejectedCount = 0;
    selection[0].padding = uint2(0, 0);
    lodHistory[0] = representation;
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
void ASMain(uint3 groupId : SV_GroupID, uint groupThreadId : SV_GroupThreadID)
{
    if (groupThreadId == 0)
    {
        sharedPayload.count = 0;
        visibleTriangles = 0;
        visibleOccluded = 0;
    }
    GroupMemoryBarrierWithGroupSync();

    const uint selected = selection[0].representation;
    const uint lane = groupId.x * 64 + groupThreadId;
    const uint testedCount = latePass == 0 ? meshletCountsPacked[selected] : selection[0].rejectedCount;
    if (lane < testedCount)
    {
        const uint index = latePass == 0 ? firstMeshletsPacked[selected] + lane : rejected[lane];
        const GpuMeshlet meshlet = meshlets[index];
        const InstanceData instance = instances[0];
        const float scale = length(instance.world[0].xyz);
        float3 center;
        float radius;
        if (meshlet.representation == 2)
        {
            center = instance.world[3].xyz;
            radius = scale;
        }
        else
        {
            center = mul(float4(meshlet.center, 1.0), instance.world).xyz;
            radius = meshlet.radius * scale;
        }
        bool visible = true;
        [unroll] for (uint planeIndex = 0; planeIndex < 6; ++planeIndex)
        {
            if (dot(frustumPlanes[planeIndex].xyz, center) + frustumPlanes[planeIndex].w < -radius)
            {
                visible = false;
            }
        }

        if (meshlet.representation != 2)
        {
            const float3x3 normalMatrix = float3x3(instance.normal0, instance.normal1, instance.normal2);
            const float3 transformedAxis = mul(meshlet.coneAxis, normalMatrix);
            const float axisLength = length(transformedAxis);
            const float3 toCenter = center - eye;
            if (axisLength > 0.0 &&
                dot(toCenter, transformedAxis / axisLength) >= meshlet.coneCutoff * length(toCenter) + radius)
            {
                visible = false;
            }
        }

        if (visible && occludedByHiZ(center, radius))
        {
            visible = false;
            if (latePass == 0)
            {
                uint rejectedIndex;
                InterlockedAdd(selection[0].rejectedCount, 1, rejectedIndex);
                rejected[rejectedIndex] = index;
                InterlockedAdd(visibleOccluded, 1);
            }
        }

        if (visible)
        {
            uint outputIndex;
            InterlockedAdd(sharedPayload.count, 1, outputIndex);
            sharedPayload.ids[outputIndex] = index;
            InterlockedAdd(visibleTriangles, meshlet.triangleCount);
        }
    }
    GroupMemoryBarrierWithGroupSync();

    if (groupThreadId == 0)
    {
        GroupCounters counters;
        counters.tested = min(64, testedCount - min(testedCount, groupId.x * 64));
        counters.drawn = sharedPayload.count;
        counters.triangles = visibleTriangles;
        counters.occluded = visibleOccluded;
        counters.representation = selected;
        counters.padding = uint3(0, 0, 0);
        groupCounters[groupId.x] = counters;
    }
    DispatchMesh(sharedPayload.count, 1, 1, sharedPayload);
}

[outputtopology("triangle")]
[numthreads(64, 1, 1)]
void MSMain(
    uint3 groupId : SV_GroupID,
    uint groupThreadId : SV_GroupThreadID,
    in payload MeshletPayload payload,
    out vertices VertexOutput outputVertices[64],
    out indices uint3 outputTriangles[124])
{
    const GpuMeshlet meshlet = meshlets[payload.ids[groupId.x]];
    const InstanceData instance = instances[0];
    SetMeshOutputCounts(meshlet.vertexCount, meshlet.triangleCount);

    if (groupThreadId < meshlet.vertexCount)
    {
        const uint sourceIndex = vertexRemap[meshlet.vertexOffset + groupThreadId];
        const MeshVertex source = sourceVertices[sourceIndex];
        VertexOutput output;
        output.uv = source.position.xy;
        output.representation = meshlet.representation;
        output.color = instance.color;
        if (meshlet.representation == 2)
        {
            const float3 center = instance.world[3].xyz;
            const float scale = max(length(instance.world[0].xyz),
                max(length(instance.world[1].xyz), length(instance.world[2].xyz)));
            const float3 offset = (cameraRight * source.position.x + cameraUp * source.position.y) * 2.0 * scale;
            output.position = mul(float4(center + offset, 1.0), viewProjection);
            output.normal = float3(0.0, 0.0, 0.0);
        }
        else
        {
            const float3x3 normalMatrix = float3x3(instance.normal0, instance.normal1, instance.normal2);
            output.position = mul(mul(float4(source.position, 1.0), instance.world), viewProjection);
            output.normal = mul(source.normal, normalMatrix);
        }
        outputVertices[groupThreadId] = output;
    }

    for (uint triangleIndex = groupThreadId; triangleIndex < meshlet.triangleCount; triangleIndex += 64)
    {
        const uint offset = meshlet.triangleOffset + triangleIndex * 3;
        outputTriangles[triangleIndex] = uint3(
            localTriangles[offset], localTriangles[offset + 1], localTriangles[offset + 2]);
    }
}

float4 PSMain(VertexOutput input) : SV_TARGET
{
    if (input.representation == 2)
    {
        const float2 disk = input.uv * 2.0;
        const float radiusSquared = dot(disk, disk);
        if (radiusSquared > 1.0) discard;
        const float3 towardEye = normalize(cross(cameraRight, cameraUp));
        const float3 normal = normalize(
            cameraRight * disk.x + cameraUp * disk.y + towardEye * sqrt(max(1.0 - radiusSquared, 0.0)));
        const float diffuse = max(dot(normal, normalize(-lightDirection)), 0.0);
        return float4(input.color * (0.25 + 0.75 * diffuse), 1.0);
    }
    const float diffuse = max(dot(normalize(input.normal), normalize(-lightDirection)), 0.0);
    const float light = 0.25 + 0.75 * diffuse;
    return float4(input.color * light, 1.0);
}
