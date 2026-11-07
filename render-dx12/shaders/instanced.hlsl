cbuffer SceneConstants : register(b0)
{
    row_major float4x4 viewProjection;
    float3 lightDirection;
    float padding;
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
    float3 normal : NORMAL;
    float3 color : COLOR0;
};

VertexOutput VSMain(VertexInput input)
{
    float4x4 world = float4x4(input.world0, input.world1, input.world2, input.world3);
    float3x3 normalMatrix = float3x3(input.normal0, input.normal1, input.normal2);
    VertexOutput output;
    float4 worldPosition = mul(float4(input.position, 1.0), world);
    output.position = mul(worldPosition, viewProjection);
    output.normal = mul(input.normal, normalMatrix);
    output.color = input.color;
    return output;
}

float4 PSMain(VertexOutput input) : SV_TARGET
{
    float diffuse = max(dot(normalize(input.normal), normalize(-lightDirection)), 0.0);
    float light = 0.25 + 0.75 * diffuse;
    return float4(input.color * light, 1.0);
}
