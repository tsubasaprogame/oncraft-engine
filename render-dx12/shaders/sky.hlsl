cbuffer SkyConstants : register(b0)
{
    row_major float4x4 inverseViewProjection;
    float brightness;
    float saturation;
    float timeSeconds;
    int mode;
    float2 nebulaEnabled;
    int quality;
    float skySeed;
    float3 viewForward;
    float nebulaIntensity;
    float starIntensity;
    float parallaxStrength;
    int starCount;
    int packedPadding;
    float4 palette[7];
    float4 starA[3];
    float4 starB[3];
    float4 starC[3];
    float4 galaxyA;
    float4 galaxyB;
    float4 galaxyC;
    float4 galaxyD;
    float4 galaxyE;
    float3 cameraPosition;
    float layeredPadding;
    float4 layeredA[12];
    float4 layeredB[12];
    int4 layeredOrder[4];
    float4 textureUv[3];
};

Texture2DArray<float4> panoramas : register(t0);
Texture2D<float4> galaxySprite : register(t1);
SamplerState linearSampler : register(s0);

static const float PI = 3.141592653589793;
static const float TAU = 6.283185307179586;

struct VertexOutput
{
    float4 position : SV_POSITION;
    float2 ndc : TEXCOORD0;
};

VertexOutput VSMain(uint vertexId : SV_VertexID)
{
    float2 corner = float2((vertexId << 1) & 2, vertexId & 2);
    VertexOutput output;
    output.ndc = corner * 2.0 - 1.0;
    output.position = float4(output.ndc, 1.0, 1.0);
    return output;
}

float3 rotateY(float3 value, float angle)
{
    float c = cos(angle);
    float s = sin(angle);
    return float3(c * value.x + s * value.z, value.y, -s * value.x + c * value.z);
}

uint hashUint(uint value)
{
    value ^= value >> 16;
    value *= 0x7feb352dU;
    value ^= value >> 15;
    value *= 0x846ca68bU;
    return value ^ (value >> 16);
}

float hash31(float3 samplePoint)
{
    int3 cell = int3(floor(samplePoint));
    uint hash = uint(cell.x) * 0x8da6b343U
        ^ uint(cell.y) * 0xd8163841U
        ^ uint(cell.z) * 0xcb1ab31fU
        ^ uint(int(skySeed)) * 0x9e3779b9U;
    return float(hashUint(hash)) * (1.0 / 4294967295.0);
}

float4 textureNebulaLayer(
    int slice,
    float4 uvTransform,
    float3 direction,
    float3 center,
    float angularSize,
    float rotation,
    float opacity)
{
    float3 normal = normalize(center);
    float3 right = normalize(cross(float3(0.0, 1.0, 0.0), normal));
    float3 up = normalize(cross(normal, right));
    float facing = dot(direction, normal);
    if (facing <= 0.01) return float4(0.0, 0.0, 0.0, 0.0);
    float2 projected = float2(dot(direction, right), dot(direction, up)) / facing;
    float c = cos(rotation);
    float s = sin(rotation);
    projected = float2(c * projected.x + s * projected.y, -s * projected.x + c * projected.y);
    float2 uv = projected / angularSize + 0.5;
    if (any(uv < 0.0) || any(uv > 1.0)) return float4(0.0, 0.0, 0.0, 0.0);
    float2 arrayUv = uv * uvTransform.xy + uvTransform.zw;
    float4 nebula = panoramas.Sample(linearSampler, float3(arrayUv, slice));
    float edgeFade = 1.0 - smoothstep(0.30, 0.50, length(uv - 0.5));
    nebula.a *= edgeFade * opacity;
    return float4(nebula.rgb * nebula.a, nebula.a);
}

float3 over(float3 background, float4 layer)
{
    return background * (1.0 - layer.a) + layer.rgb;
}

float3 viewDirection(float2 ndc)
{
    float4 nearPoint = mul(float4(ndc, 0.0, 1.0), inverseViewProjection);
    float4 farPoint = mul(float4(ndc, 1.0, 1.0), inverseViewProjection);
    float3 direction = normalize(farPoint.xyz / farPoint.w - nearPoint.xyz / nearPoint.w);
    return rotateY(direction, -timeSeconds * TAU / 2400.0);
}

float4 finishColor(float3 color)
{
    float luminance = dot(color, float3(0.2126, 0.7152, 0.0722));
    return float4((luminance + (color - luminance) * saturation) * brightness, 1.0);
}

float3 spatialDirection(float3 direction, float depth, float rotation, float3 drift)
{
    float3 samplePoint = direction + cameraPosition * parallaxStrength * 0.0008 / max(depth, 0.01);
    samplePoint = rotateY(samplePoint, radians(rotation) * timeSeconds);
    return normalize(samplePoint + drift * timeSeconds);
}

float2 layeredUv(float3 direction, int index)
{
    float4 a = layeredA[index];
    float3 samplePoint = spatialDirection(direction, a.x, a.z, layeredB[index].xyz);
    return float2(atan2(samplePoint.z, samplePoint.x) / TAU + 0.5,
        0.5 - asin(clamp(samplePoint.y, -1.0, 1.0)) / PI);
}

float4 layeredSampleArray(int slice, float2 uv, float opacity, bool additive)
{
    float2 dx = ddx(uv), dy = ddy(uv);
    dx.x = frac(dx.x + 0.5) - 0.5;
    dy.x = frac(dy.x + 0.5) - 0.5;
    float4 texel = panoramas.SampleGrad(linearSampler, float3(uv, slice), dx, dy);
    float alpha = clamp(texel.a * opacity, 0.0, 1.0);
    return float4(texel.rgb * alpha, additive ? 0.0 : alpha);
}

float4 layeredSampleGalaxy(float2 uv, float opacity)
{
    float2 dx = ddx(uv), dy = ddy(uv);
    dx.x = frac(dx.x + 0.5) - 0.5;
    dy.x = frac(dy.x + 0.5) - 0.5;
    float4 texel = galaxySprite.SampleGrad(linearSampler, uv, dx, dy);
    float alpha = clamp(texel.a * opacity, 0.0, 1.0);
    return float4(texel.rgb * alpha, 0.0);
}

float4 sampleLayeredGalaxy(float3 direction)
{
    if (galaxyA.w < 0.5) return float4(0, 0, 0, 0);
    float3 normal = spatialDirection(normalize(galaxyA.xyz), galaxyB.x, 0.0, galaxyE.xyz);
    float facing = dot(direction, normal);
    if (facing <= 0.01) return float4(0, 0, 0, 0);
    float3 right = normalize(cross(float3(0.0, 1.0, 0.0), normal));
    float3 up = normalize(cross(normal, right));
    float2 projected = float2(dot(direction, right), dot(direction, up)) / facing;
    float roll = radians(galaxyC.x) + radians(galaxyD.z) * timeSeconds;
    float c = cos(roll), s = sin(roll);
    projected = float2(c * projected.x + s * projected.y, -s * projected.x + c * projected.y);
    projected.y /= max(0.12, sin(radians(galaxyB.w)));
    float2 uv = projected / (2.0 * max(tan(radians(galaxyB.z) * 0.5), 0.001)) + 0.5;
    if (any(uv < 0.0) || any(uv > 1.0)) return float4(0, 0, 0, 0);
    return layeredSampleGalaxy(uv, galaxyC.w);
}

float3 spatialStarCell(
    float3 cell,
    float3 samplePoint,
    float4 a,
    float4 b,
    float cells,
    float radius,
    float nebulaPresence)
{
    float3 offset = float3(b.z * 0.071, b.z * 0.113, b.z * 0.137);
    float presence = hash31(cell + offset);
    float3 starPosition = float3(0.25, 0.25, 0.25) + 0.5 * float3(
        hash31(cell + offset + 11.3),
        hash31(cell + offset + 37.7),
        hash31(cell + offset + 73.1));
    float3 localDelta = (samplePoint - cell - starPosition) / cells;
    float distanceToStar = length(localDelta);
    float antialias = max(length(fwidth(samplePoint)) / cells, 0.00001);
    if (presence > a.x * 0.17 * lerp(0.025, 1.0, nebulaPresence)) return float3(0, 0, 0);
    float3 starDirection = normalize(cell + starPosition);
    float3 referenceUp = abs(starDirection.y) > 0.95 ? float3(1.0, 0.0, 0.0) : float3(0.0, 1.0, 0.0);
    float3 starRight = normalize(cross(referenceUp, starDirection));
    float3 starUp = normalize(cross(starDirection, starRight));
    float2 delta = float2(dot(localDelta, starRight), dot(localDelta, starUp));
    float filteredRadius = max(radius, antialias * 0.75);
    float energy = clamp(radius * radius / max(filteredRadius * filteredRadius, 0.0000000001), 0.0, 1.0);
    float core = (1.0 - smoothstep(filteredRadius * 0.30, filteredRadius + antialias, distanceToStar)) * energy;
    float compactSupport = 1.0 - smoothstep(0.14 / cells, 0.22 / cells, distanceToStar);
    float glow = exp(-distanceToStar * distanceToStar / max(radius * radius * 5.0, 0.0000000001))
        * 0.22 * compactSupport;
    float rays = 0.0;
    if (quality == 0 && a.y > 2.0)
    {
        float rayLength = min(radius * 4.5, 0.20 / cells);
        float horizontal = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.y)))
            * (1.0 - smoothstep(radius, rayLength, abs(delta.x)));
        float vertical = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.x)))
            * (1.0 - smoothstep(radius, rayLength, abs(delta.y)));
        rays = (horizontal + vertical) * 0.24 * compactSupport;
    }
    float3 temperature = lerp(palette[5].rgb, palette[6].rgb, hash31(cell + offset + 101.9));
    return temperature * (core + glow + rays) * a.z * starIntensity;
}

float3 spatialStarLayer(int index, float3 direction, float emissionAlpha)
{
    float4 a = starA[index];
    float4 b = starB[index];
    if (b.w < 0.5 || a.x <= 0.0 || a.z <= 0.0) return float3(0, 0, 0);
    float3 samplePoint = spatialDirection(direction, a.w, b.y, starC[index].xyz);
    float cells = 19.0 + 15.0 / max(a.y, 0.25);
    samplePoint *= cells;
    float3 baseCell = floor(samplePoint) + step(float3(0.5, 0.5, 0.5), frac(samplePoint)) - 1.0;
    float radius = lerp(0.018, 0.075, clamp(a.y / 3.0, 0.0, 1.0)) / cells;
    float nebulaPresence = smoothstep(0.025, 0.32, emissionAlpha);
    float3 color = float3(0, 0, 0);
    [unroll] for (int z = 0; z <= 1; ++z)
    {
        [unroll] for (int y = 0; y <= 1; ++y)
        {
            [unroll] for (int x = 0; x <= 1; ++x)
            {
                float3 cell = baseCell + float3(x, y, z);
                color += spatialStarCell(cell, samplePoint, a, b, cells, radius, nebulaPresence);
            }
        }
    }
    return color;
}

float3 layeredColor(float3 direction)
{
    float3 color = palette[0].rgb;
    float emissionAlpha = layeredSampleArray(1, layeredUv(direction, 1), 1.0, false).a;
    [loop] for (int orderIndex = 0; orderIndex < 16; ++orderIndex)
    {
        int id = layeredOrder[orderIndex / 4][orderIndex % 4];
        if (id == 0)
        {
            color = over(color, sampleLayeredGalaxy(direction));
        }
        else if (id >= 1 && id <= 3)
        {
            color += spatialStarLayer(id - 1, direction, emissionAlpha);
        }
        else if (id >= 4)
        {
            int index = id - 4;
            float4 a = layeredA[index];
            if (a.w < 0.5) continue;
            float2 uv = layeredUv(direction, index);
            bool additive = layeredB[index].w > 0.5;
            float4 layer = layeredSampleArray(index, uv, a.y, additive);
            color = over(color, layer);
        }
    }
    return float3(1, 1, 1) - exp(-color * 1.18);
}

float4 PSMain(VertexOutput input) : SV_TARGET
{
    float3 direction = viewDirection(input.ndc);
    float3 color;
    if (mode == 2)
    {
        return finishColor(layeredColor(direction));
    }
    float2 uv = float2(
        atan2(direction.z, direction.x) / (2.0 * PI) + 0.5,
        0.5 - asin(clamp(direction.y, -1.0, 1.0)) / PI);
    float2 uvDx = ddx(uv);
    float2 uvDy = ddy(uv);
    uvDx.x = frac(uvDx.x + 0.5) - 0.5;
    uvDy.x = frac(uvDy.x + 0.5) - 0.5;
    float2 backgroundUv = uv * textureUv[0].xy + textureUv[0].zw;
    color = panoramas.SampleGrad(
        linearSampler, float3(backgroundUv, 0),
        uvDx * textureUv[0].xy, uvDy * textureUv[0].xy).rgb;
    float4 cyan = textureNebulaLayer(
        1, textureUv[1], direction, float3(0.15, 0.05, -1.0), 0.85,
        timeSeconds * TAU / 720.0, 0.12) * nebulaEnabled.x;
    float4 violet = textureNebulaLayer(
        2, textureUv[2], direction, float3(-0.70, 0.25, 0.65), 1.05,
        -timeSeconds * TAU / 1080.0, 0.10) * nebulaEnabled.y;
    color = over(over(color, cyan), violet);
    return finishColor(color);
}
