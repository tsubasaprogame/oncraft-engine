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
};

Texture2D<float4> panorama : register(t0);
Texture2D<float4> nebula0 : register(t1);
Texture2D<float4> nebula1 : register(t2);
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

float hash31(float3 samplePoint)
{
    return frac(sin(dot(samplePoint, float3(127.1, 311.7, 74.7)) + skySeed * 0.013) * 43758.5453123);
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
        amplitude *= 0.5;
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
    float cloud = smoothstep(0.38, 0.69, field) * a.w;
    float ridge = pow(smoothstep(0.51, 0.72, field), 2.4);
    float darkDust = smoothstep(0.28, 0.61, field);
    float alpha = clamp(cloud * 0.48 + ridge * 0.66, 0.0, 0.96) * b.x;
    alpha *= lerp(0.24, 1.0, darkDust);
    float3 body = lerp(palette[1].rgb, palette[2].rgb, smoothstep(0.31, 0.68, field));
    body *= d.x;
    body += palette[4].rgb * cloud * d.z * 0.38;
    body += palette[3].rgb * ridge * d.y * 1.35;
    body *= lerp(0.20, 1.0, darkDust);
    return float4(body * alpha * nebulaIntensity, clamp(alpha * nebulaIntensity, 0.0, 0.97));
}

float3 spiralGalaxy(float3 direction)
{
    if (galaxyA.w < 0.5) return float3(0, 0, 0);
    float3 normal = normalize(galaxyA.xyz);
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
    float dustLane = pow(0.5 + 0.5 * cos(spiral + 0.72), 9.0);
    float envelope = 1.0 - smoothstep(0.72, 1.30, radius);
    float disk = exp(-radius * 3.4) * galaxyD.x * envelope;
    float core = exp(-radius * radius * 25.0) * galaxyC.w;
    float armLight = arms * exp(-radius * 2.15) * smoothstep(0.035, 0.16, radius) * envelope;
    float3 seedPoint = galaxyD.w * 0.17 + galaxyE.xyz * timeSeconds;
    float detail = fbm(float3(samplePoint * 7.0, 2.7) + seedPoint, quality == 1 ? 1 : 3);
    float clusters = pow(max(valueNoise3(float3(samplePoint * 36.0, 8.1) + seedPoint), 0.0), 13.0) * armLight;
    float dust = dustLane * exp(-radius * 1.8) * galaxyD.y * lerp(0.55, 1.0, detail);
    float3 color = palette[2].rgb * disk * (0.38 + detail * 0.48);
    color += lerp(palette[4].rgb, palette[3].rgb, detail) * armLight * (0.62 + detail * 0.72);
    color += palette[3].rgb * (core * 1.45 + clusters * 3.0);
    color *= 1.0 - clamp(dust * 0.74, 0.0, 0.88);
    return color * 0.74;
}

float3 starLayer(int index, float3 direction)
{
    float4 a = starA[index];
    float4 b = starB[index];
    if (b.w < 0.5 || a.x <= 0.0 || a.z <= 0.0) return float3(0, 0, 0);
    float4 pseudoNebula = float4(a.w, b.x, 1.0, 0.0);
    float4 motion = float4(0.0, 0.0, 0.0, b.y);
    float3 samplePoint = layerPoint(direction, pseudoNebula, motion, starC[index]);
    float cells = 19.0 + 15.0 / max(a.y, 0.25);
    samplePoint *= cells;
    float3 cell = floor(samplePoint);
    float3 local = frac(samplePoint);
    float3 offset = float3(b.z * 0.071, b.z * 0.113, b.z * 0.137);
    float presence = hash31(cell + offset);
    if (presence > a.x * 0.17) return float3(0, 0, 0);
    float3 starPosition = float3(
        hash31(cell + offset + 11.3),
        hash31(cell + offset + 37.7),
        hash31(cell + offset + 73.1));
    float3 delta = local - starPosition;
    float distanceToStar = length(delta);
    float radius = lerp(0.025, 0.115, clamp(a.y / 3.0, 0.0, 1.0));
    float antialias = max(fwidth(distanceToStar), 0.004);
    float core = 1.0 - smoothstep(radius * 0.30, radius + antialias, distanceToStar);
    float glow = exp(-distanceToStar * distanceToStar / max(radius * radius * 5.0, 0.0001)) * 0.32;
    float3 edge = min(local, 1.0 - local);
    float boundaryFade = smoothstep(0.0, 0.09, min(edge.x, min(edge.y, edge.z)));
    float rays = 0.0;
    if (quality == 0 && a.y > 2.0)
    {
        float horizontal = (1.0 - smoothstep(0.0, radius * 0.20, abs(delta.y)))
            * (1.0 - smoothstep(radius, radius * 4.5, abs(delta.x)));
        float vertical = (1.0 - smoothstep(0.0, radius * 0.20, abs(delta.x)))
            * (1.0 - smoothstep(radius, radius * 4.5, abs(delta.y)));
        rays = (horizontal + vertical) * 0.24;
    }
    float3 temperature = lerp(palette[5].rgb, palette[6].rgb, hash31(cell + offset + 101.9));
    return temperature * (core + glow + rays) * a.z * starIntensity * boundaryFade;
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

float4 PSMain(VertexOutput input) : SV_TARGET
{
    float3 direction = viewDirection(input.ndc);
    float2 uv = float2(
        atan2(direction.z, direction.x) / (2.0 * PI) + 0.5,
        0.5 - asin(clamp(direction.y, -1.0, 1.0)) / PI);
    float2 uvDx = ddx(uv);
    float2 uvDy = ddy(uv);
    uvDx.x = frac(uvDx.x + 0.5) - 0.5;
    uvDy.x = frac(uvDy.x + 0.5) - 0.5;
    float3 color = panorama.SampleGrad(linearSampler, uv, uvDx, uvDy).rgb;
    float4 cyan = textureNebulaLayer(
        nebula0, direction, float3(0.15, 0.05, -1.0), 0.85,
        timeSeconds * TAU / 720.0, 0.12) * nebulaEnabled.x;
    float4 violet = textureNebulaLayer(
        nebula1, direction, float3(-0.70, 0.25, 0.65), 1.05,
        -timeSeconds * TAU / 1080.0, 0.10) * nebulaEnabled.y;
    color = over(over(color, cyan), violet);
    return finishColor(color);
}
