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
    uint meshletCount;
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
    uint padding;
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

struct GroupCounters
{
    uint tested;
    uint drawn;
    uint triangles;
    uint padding;
};

struct MeshletPayload
{
    uint count;
    uint ids[64];
};

struct VertexOutput
{
    float4 position : SV_POSITION;
    float3 normal : NORMAL;
    float3 color : COLOR0;
};

StructuredBuffer<MeshVertex> sourceVertices : register(t0);
StructuredBuffer<GpuMeshlet> meshlets : register(t1);
StructuredBuffer<uint> vertexRemap : register(t2);
StructuredBuffer<uint> localTriangles : register(t3);
StructuredBuffer<InstanceData> instances : register(t4);
RWStructuredBuffer<GroupCounters> groupCounters : register(u0);

groupshared MeshletPayload sharedPayload;
groupshared uint visibleTriangles;

[numthreads(64, 1, 1)]
void ASMain(uint3 groupId : SV_GroupID, uint groupThreadId : SV_GroupThreadID)
{
    if (groupThreadId == 0)
    {
        sharedPayload.count = 0;
        visibleTriangles = 0;
    }
    GroupMemoryBarrierWithGroupSync();

    const uint index = groupId.x * 64 + groupThreadId;
    if (index < meshletCount)
    {
        const GpuMeshlet meshlet = meshlets[index];
        const InstanceData instance = instances[0];
        const float3 center = mul(float4(meshlet.center, 1.0), instance.world).xyz;
        const float scale = length(instance.world[0].xyz);
        const float radius = meshlet.radius * scale;
        bool visible = true;
        [unroll] for (uint planeIndex = 0; planeIndex < 6; ++planeIndex)
        {
            if (dot(frustumPlanes[planeIndex].xyz, center) + frustumPlanes[planeIndex].w < -radius)
            {
                visible = false;
            }
        }

        const float3x3 normalMatrix = float3x3(instance.normal0, instance.normal1, instance.normal2);
        const float3 transformedAxis = mul(meshlet.coneAxis, normalMatrix);
        const float axisLength = length(transformedAxis);
        const float3 toCenter = center - eye;
        if (axisLength > 0.0 &&
            dot(toCenter, transformedAxis / axisLength) >= meshlet.coneCutoff * length(toCenter) + radius)
        {
            visible = false;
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
        counters.tested = min(64, meshletCount - min(meshletCount, groupId.x * 64));
        counters.drawn = sharedPayload.count;
        counters.triangles = visibleTriangles;
        counters.padding = 0;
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
        const float3x3 normalMatrix = float3x3(instance.normal0, instance.normal1, instance.normal2);
        VertexOutput output;
        output.position = mul(mul(float4(source.position, 1.0), instance.world), viewProjection);
        output.normal = mul(source.normal, normalMatrix);
        output.color = instance.color;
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
    const float diffuse = max(dot(normalize(input.normal), normalize(-lightDirection)), 0.0);
    const float light = 0.25 + 0.75 * diffuse;
    return float4(input.color * light, 1.0);
}
