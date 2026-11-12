cbuffer SceneConstants : register(b0)
{
    row_major float4x4 viewProjection;
    float3 lightDirection;
    float padding;
    float3 cameraRight;
    float cameraRightPadding;
    float3 cameraUp;
    float cameraUpPadding;
};

struct VertexInput
{
    float3 position : POSITION;
    float3 normal : NORMAL;
    float4 world0 : TEXCOORD0;
    float4 world1 : TEXCOORD1;
    float4 world2 : TEXCOORD2;
    float4 world3 : TEXCOORD3;
    float3 normal0 : TEXCOORD4;
    float3 normal1 : TEXCOORD5;
    float3 normal2 : TEXCOORD6;
    float3 color : COLOR0;
};

struct VertexOutput
{
    float4 position : SV_POSITION;
    float2 uv : TEXCOORD0;
    float3 color : COLOR0;
};

VertexOutput VSImpostor(VertexInput input)
{
    const float4x4 world = float4x4(input.world0, input.world1, input.world2, input.world3);
    const float3 center = world[3].xyz;
    const float scale = max(length(world[0].xyz), max(length(world[1].xyz), length(world[2].xyz)));
    const float3 offset = (cameraRight * input.position.x + cameraUp * input.position.y) * 2.0 * scale;
    VertexOutput output;
    output.position = mul(float4(center + offset, 1.0), viewProjection);
    output.uv = input.position.xy;
    output.color = input.color;
    return output;
}

float4 PSImpostor(VertexOutput input) : SV_TARGET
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
