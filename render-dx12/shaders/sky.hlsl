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
    int nebulaCount;
    int starCount;
    float4 palette[7];
    float4 nebulaA[4];
    float4 nebulaB[4];
    float4 nebulaC[4];
    float4 nebulaD[4];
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
    float4 layeredA[4];
    float4 layeredB[4];
    int4 layeredOrder[2];
};

Texture2D<float4> farHaze : register(t0);
Texture2D<float4> mainEmission : register(t1);
Texture2D<float4> dust : register(t2);
Texture2D<float4> nearFilaments : register(t3);
Texture2D<float4> galaxySprite : register(t4);
#define panorama farHaze
#define nebula0 mainEmission
#define nebula1 dust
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

float valueNoise3(float3 samplePoint)
{
    float3 cell = floor(samplePoint);
    float3 local = frac(samplePoint);
    local = local * local * (3.0 - 2.0 * local);
    float n000 = hash31(cell + float3(0, 0, 0));
    float n100 = hash31(cell + float3(1, 0, 0));
    float n010 = hash31(cell + float3(0, 1, 0));
    float n110 = hash31(cell + float3(1, 1, 0));
    float n001 = hash31(cell + float3(0, 0, 1));
    float n101 = hash31(cell + float3(1, 0, 1));
    float n011 = hash31(cell + float3(0, 1, 1));
    float n111 = hash31(cell + float3(1, 1, 1));
    return lerp(
        lerp(lerp(n000, n100, local.x), lerp(n010, n110, local.x), local.y),
        lerp(lerp(n001, n101, local.x), lerp(n011, n111, local.x), local.y), local.z);
}

float fbm(float3 samplePoint, int octaves)
{
    float sum = 0.0;
    float amplitude = 0.52;
    float normalization = 0.0;
    [loop] for (int octave = 0; octave < 6; ++octave)
    {
        if (octave >= octaves) break;
        sum += valueNoise3(samplePoint) * amplitude;
        normalization += amplitude;
        samplePoint = samplePoint * 2.03 + float3(17.1, 9.2, 13.7);
        amplitude *= 0.58;
    }
    return sum / max(normalization, 0.0001);
}

float2 cameraAngles()
{
    float3 forward = normalize(viewForward);
    return float2(atan2(forward.x, -forward.z), asin(clamp(forward.y, -1.0, 1.0)));
}

float3 layerPoint(float3 direction, float4 a, float4 b, float4 c)
{
    float depthScale = 1.0 / max(a.x, 0.25);
    float2 angles = cameraAngles() * a.y * parallaxStrength / max(sqrt(a.x), 0.5);
    float3 parallax = float3(angles.x * 0.42, angles.y * 0.42, angles.x * 0.12);
    float3 samplePoint = direction * a.z * depthScale + parallax + c.xyz * timeSeconds;
    return rotateY(samplePoint, radians(b.w) * timeSeconds);
}

float4 proceduralNebula(int index, float3 direction)
{
    float4 a = nebulaA[index];
    float4 b = nebulaB[index];
    float4 c = nebulaC[index];
    float4 d = nebulaD[index];
    if (d.w < 0.5 || a.w <= 0.0 || b.x <= 0.0) return float4(0, 0, 0, 0);
    float3 samplePoint = layerPoint(direction, a, b, c);
    int octaves = min((int)(b.z + 0.5), quality == 1 ? 3 : 6);
    int warpOctaves = quality == 1 ? 2 : 3;
    float3 warp = float3(
        fbm(samplePoint + float3(11.7, 3.1, 8.4), warpOctaves),
        fbm(samplePoint + float3(37.1, 19.3, 5.2), warpOctaves),
        fbm(samplePoint + float3(71.3, 7.8, 29.4), warpOctaves)) - 0.5;
    float field = fbm(samplePoint + warp * b.y + float3(c.w * timeSeconds, c.w * timeSeconds, c.w * timeSeconds), octaves);
    float billow = valueNoise3(samplePoint * 4.8 + warp * 1.5);
    field = clamp(field + (billow - 0.5) * 0.16, 0.0, 1.0);
    float dustField = fbm(samplePoint * 0.62 + warp * 0.35 + float3(41.2, 17.8, 9.3), min(octaves, 3));
    float cloud = smoothstep(0.40, 0.68, field) * a.w;
    float filament = exp(-abs(field - 0.57) * 30.0) * smoothstep(0.43, 0.60, field);
    float darkDust = smoothstep(0.30, 0.66, dustField);
    float ridge = filament * lerp(0.25, 1.0, darkDust);
    float alpha = clamp(cloud * 0.55 + ridge * 0.09, 0.0, 0.94) * b.x;
    alpha *= lerp(0.70, 1.0, darkDust);
    float3 body = lerp(palette[1].rgb, palette[2].rgb, smoothstep(0.32, 0.66, field)) * d.x;
    float3 accentBody = palette[4].rgb * d.z * (0.45 + cloud * 0.55);
    body = lerp(body, accentBody, smoothstep(0.42, 0.70, dustField) * 0.58);
    body += palette[3].rgb * ridge * d.y * 1.35;
    body *= lerp(0.05, 1.35, darkDust);
    float granulation = valueNoise3(samplePoint * 21.0 + warp * 2.0);
    body *= lerp(0.35, 1.75, granulation);
    alpha *= lerp(0.86, 1.08, granulation);
    return float4(body * alpha * nebulaIntensity * 2.8, clamp(alpha, 0.0, 0.97));
}

float3 spiralGalaxy(float3 direction)
{
    if (galaxyA.w < 0.5) return float3(0, 0, 0);
    float depthScale = 1.0 / max(galaxyB.x, 0.25);
    float2 angles = cameraAngles() * galaxyB.y * parallaxStrength / max(sqrt(galaxyB.x), 0.5);
    float3 normal = rotateY(normalize(galaxyA.xyz), angles.x * 0.35);
    normal = normalize(normal + float3(0.0, angles.y * 0.35, 0.0) + galaxyE.xyz * timeSeconds * depthScale);
    float facing = dot(direction, normal);
    if (facing <= 0.15) return float3(0, 0, 0);
    float3 right = normalize(cross(float3(0.0, 1.0, 0.0), normal));
    float3 up = normalize(cross(normal, right));
    float2 samplePoint = float2(dot(direction, right), dot(direction, up)) / facing;
    float roll = radians(galaxyC.x) + radians(galaxyD.z) * timeSeconds;
    float cr = cos(roll);
    float sr = sin(roll);
    samplePoint = float2(cr * samplePoint.x + sr * samplePoint.y, -sr * samplePoint.x + cr * samplePoint.y);
    samplePoint.y /= max(0.12, sin(radians(galaxyB.w)));
    samplePoint /= max(tan(radians(galaxyB.z) * 0.5), 0.001);
    float radius = length(samplePoint);
    if (radius > 1.35) return float3(0, 0, 0);
    float angle = atan2(samplePoint.y, samplePoint.x);
    float spiral = galaxyC.y * angle - galaxyC.z * log(radius + 0.075);
    float arms = pow(0.5 + 0.5 * cos(spiral), 5.0);
    float dustLane = pow(0.5 + 0.5 * cos(spiral + 0.64), 12.0);
    float envelope = 1.0 - smoothstep(0.72, 1.30, radius);
    float disk = exp(-radius * 2.6) * galaxyD.x * envelope;
    float core = exp(-radius * radius * 18.0) * galaxyC.w;
    float3 seedPoint = galaxyD.w * 0.17 + galaxyE.xyz * timeSeconds;
    float detail = fbm(float3(samplePoint * 7.0, 2.7) + seedPoint, quality == 1 ? 1 : 3);
    float clumps = fbm(float3(samplePoint * 15.0, 5.3) + seedPoint, quality == 1 ? 1 : 3);
    float fine = valueNoise3(float3(samplePoint * 85.0, 8.1) + seedPoint);
    float armLight = arms * exp(-radius * 1.55) * smoothstep(0.035, 0.14, radius)
        * envelope * lerp(0.30, 1.65, clumps);
    float clusters = smoothstep(0.70, 0.93, fine) * armLight;
    float dust = dustLane * exp(-radius * 1.25) * galaxyD.y * lerp(0.35, 1.25, clumps);
    float3 color = palette[2].rgb * disk * (0.50 + detail * 0.75);
    color += lerp(palette[4].rgb, palette[3].rgb, detail) * armLight * (0.65 + detail * 0.85);
    color += palette[3].rgb * (core * 2.1 + clusters * 2.4);
    color *= 1.0 - clamp(dust * 0.88, 0.0, 0.94);
    return color * 1.15;
}

float3 starLayer(int index, float3 direction)
{
    float4 a = starA[index];
    float4 b = starB[index];
    if (b.w < 0.5 || a.x <= 0.0 || a.z <= 0.0) return float3(0, 0, 0);
    float2 angles = cameraAngles() * b.x * parallaxStrength;
    float3 samplePoint = rotateY(direction, angles.x);
    float pitchCos = cos(angles.y);
    float pitchSin = sin(angles.y);
    samplePoint = float3(samplePoint.x, pitchCos * samplePoint.y - pitchSin * samplePoint.z, pitchSin * samplePoint.y + pitchCos * samplePoint.z);
    samplePoint = samplePoint / max(a.w, 0.25) + starC[index].xyz * timeSeconds;
    samplePoint = rotateY(samplePoint, radians(b.y) * timeSeconds);
    float cells = 19.0 + 15.0 / max(a.y, 0.25);
    samplePoint *= cells;
    float3 cell = floor(samplePoint);
    float3 local = frac(samplePoint);
    float3 offset = float3(b.z * 0.071, b.z * 0.113, b.z * 0.137);
    float presence = hash31(cell + offset);
    float3 starPosition = float3(0.25, 0.25, 0.25) + 0.5 * float3(
        hash31(cell + offset + 11.3),
        hash31(cell + offset + 37.7),
        hash31(cell + offset + 73.1));
    float3 starDirection = normalize(cell + starPosition);
    float3 sampleDirection = normalize(samplePoint);
    float3 referenceUp = abs(starDirection.y) > 0.95 ? float3(1.0, 0.0, 0.0) : float3(0.0, 1.0, 0.0);
    float3 starRight = normalize(cross(referenceUp, starDirection));
    float3 starUp = normalize(cross(starDirection, starRight));
    float3 directionDelta = sampleDirection - starDirection;
    float2 delta = float2(dot(directionDelta, starRight), dot(directionDelta, starUp));
    float distanceToStar = length(directionDelta);
    float radius = lerp(0.018, 0.075, clamp(a.y / 3.0, 0.0, 1.0)) / cells;
    float antialias = max(fwidth(distanceToStar), 0.00001);
    if (presence > a.x * 0.17) return float3(0, 0, 0);
    float filteredRadius = max(radius, antialias * 0.75);
    float energy = clamp(radius * radius / max(filteredRadius * filteredRadius, 0.0000000001), 0.0, 1.0);
    float core = (1.0 - smoothstep(filteredRadius * 0.30, filteredRadius + antialias, distanceToStar)) * energy;
    float compactSupport = 1.0 - smoothstep(0.14 / cells, 0.22 / cells, distanceToStar);
    float glow = exp(-distanceToStar * distanceToStar / max(radius * radius * 5.0, 0.0000000001)) * 0.22 * compactSupport;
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

float4 textureNebulaLayer(
    Texture2D<float4> layer,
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
    float4 nebula = layer.Sample(linearSampler, uv);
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

float4 PSProcedural(VertexOutput input) : SV_TARGET
{
    float3 direction = viewDirection(input.ndc);
    float3 color = palette[0].rgb;
    color += spiralGalaxy(direction);
    [loop] for (int index = 0; index < 4; ++index)
    {
        if (index >= nebulaCount) break;
        color = over(color, proceduralNebula(index, direction));
    }
    [loop] for (int starIndex = 0; starIndex < 3; ++starIndex)
    {
        if (starIndex >= starCount) break;
        color += starLayer(starIndex, direction);
    }
    color = float3(1, 1, 1) - exp(-color * 1.18);
    return finishColor(color);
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

float4 layeredSample(Texture2D<float4> image, float2 uv, float opacity, bool additive)
{
    float2 dx = ddx(uv), dy = ddy(uv);
    dx.x = frac(dx.x + 0.5) - 0.5;
    dy.x = frac(dy.x + 0.5) - 0.5;
    float4 texel = image.SampleGrad(linearSampler, uv, dx, dy);
    float alpha = clamp(texel.a * opacity, 0.0, 1.0);
    return float4(texel.rgb * alpha, additive ? 0.0 : alpha);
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
    return layeredSample(galaxySprite, uv, galaxyC.w, true);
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
    float emissionAlpha = layeredSample(mainEmission, layeredUv(direction, 1), 1.0, false).a;
    [loop] for (int orderIndex = 0; orderIndex < 8; ++orderIndex)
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
            float4 layer;
            if (index == 0) layer = layeredSample(farHaze, uv, a.y, additive);
            else if (index == 1) layer = layeredSample(mainEmission, uv, a.y, additive);
            else if (index == 2) layer = layeredSample(dust, uv, a.y, additive);
            else layer = layeredSample(nearFilaments, uv, a.y, additive);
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
    color = panorama.SampleGrad(linearSampler, uv, uvDx, uvDy).rgb;
    float4 cyan = textureNebulaLayer(
        nebula0, direction, float3(0.15, 0.05, -1.0), 0.85,
        timeSeconds * TAU / 720.0, 0.12) * nebulaEnabled.x;
    float4 violet = textureNebulaLayer(
        nebula1, direction, float3(-0.70, 0.25, 0.65), 1.05,
        -timeSeconds * TAU / 1080.0, 0.10) * nebulaEnabled.y;
    color = over(over(color, cyan), violet);
    return finishColor(color);
}
