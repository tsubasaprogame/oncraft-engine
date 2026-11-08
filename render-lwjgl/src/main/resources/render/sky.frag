#version 330 core
in vec2 vNdc;
uniform mat4 uInverseViewProjection;
uniform sampler2D uTexture;
uniform sampler2D uNebula0;
uniform sampler2D uNebula1;
uniform sampler2D uNebula2;
uniform sampler2D uGalaxyTexture;
uniform vec2 uNebulaEnabled;
uniform float uBrightness;
uniform float uSaturation;
uniform float uTimeSeconds;
uniform int uMode;
uniform int uQuality;
uniform vec3 uViewForward;
uniform vec3 uCameraPosition;
uniform float uSkySeed;
uniform float uNebulaIntensity;
uniform float uStarIntensity;
uniform float uParallaxStrength;
uniform vec3 uPalette[7];
uniform int uNebulaCount;
uniform vec4 uNebulaA[4];
uniform vec4 uNebulaB[4];
uniform vec4 uNebulaC[4];
uniform vec4 uNebulaD[4];
uniform vec4 uLayeredA[4];
uniform vec4 uLayeredB[4];
uniform int uLayeredOrder[8];
uniform int uStarCount;
uniform vec4 uStarA[3];
uniform vec4 uStarB[3];
uniform vec4 uStarC[3];
uniform vec4 uGalaxyA;
uniform vec4 uGalaxyB;
uniform vec4 uGalaxyC;
uniform vec4 uGalaxyD;
uniform vec4 uGalaxyE;
out vec4 fragColor;
const float PI = 3.141592653589793;
const float TAU = 6.283185307179586;

vec3 rotateY(vec3 value, float angle) {
    float c = cos(angle);
    float s = sin(angle);
    return vec3(c * value.x + s * value.z, value.y, -s * value.x + c * value.z);
}

uint hashUint(uint value) {
    value ^= value >> 16;
    value *= 0x7feb352du;
    value ^= value >> 15;
    value *= 0x846ca68bu;
    return value ^ (value >> 16);
}

float hash31(vec3 point) {
    ivec3 cell = ivec3(floor(point));
    uint hash = uint(cell.x) * 0x8da6b343u
        ^ uint(cell.y) * 0xd8163841u
        ^ uint(cell.z) * 0xcb1ab31fu
        ^ uint(int(uSkySeed)) * 0x9e3779b9u;
    return float(hashUint(hash)) * (1.0 / 4294967295.0);
}

float valueNoise3(vec3 point) {
    vec3 cell = floor(point);
    vec3 local = fract(point);
    local = local * local * (3.0 - 2.0 * local);
    float n000 = hash31(cell + vec3(0, 0, 0));
    float n100 = hash31(cell + vec3(1, 0, 0));
    float n010 = hash31(cell + vec3(0, 1, 0));
    float n110 = hash31(cell + vec3(1, 1, 0));
    float n001 = hash31(cell + vec3(0, 0, 1));
    float n101 = hash31(cell + vec3(1, 0, 1));
    float n011 = hash31(cell + vec3(0, 1, 1));
    float n111 = hash31(cell + vec3(1, 1, 1));
    return mix(
        mix(mix(n000, n100, local.x), mix(n010, n110, local.x), local.y),
        mix(mix(n001, n101, local.x), mix(n011, n111, local.x), local.y), local.z
    );
}

float fbm(vec3 point, int octaves) {
    float sum = 0.0;
    float amplitude = 0.52;
    float normalization = 0.0;
    for (int octave = 0; octave < 6; ++octave) {
        if (octave >= octaves) break;
        sum += valueNoise3(point) * amplitude;
        normalization += amplitude;
        point = point * 2.03 + vec3(17.1, 9.2, 13.7);
        amplitude *= 0.58;
    }
    return sum / max(normalization, 0.0001);
}

vec2 cameraAngles() {
    vec3 forward = normalize(uViewForward);
    return vec2(atan(forward.x, -forward.z), asin(clamp(forward.y, -1.0, 1.0)));
}

vec3 layerPoint(vec3 direction, vec4 a, vec4 b, vec4 c) {
    float depthScale = 1.0 / max(a.x, 0.25);
    vec2 angles = cameraAngles() * a.y * uParallaxStrength / max(sqrt(a.x), 0.5);
    vec3 parallax = vec3(angles.x * 0.42, angles.y * 0.42, angles.x * 0.12);
    vec3 point = direction * a.z * depthScale + parallax + c.xyz * uTimeSeconds;
    return rotateY(point, radians(b.w) * uTimeSeconds);
}

vec4 proceduralNebula(int index, vec3 direction) {
    vec4 a = uNebulaA[index];
    vec4 b = uNebulaB[index];
    vec4 c = uNebulaC[index];
    vec4 d = uNebulaD[index];
    if (d.w < 0.5 || a.w <= 0.0 || b.x <= 0.0) return vec4(0.0);
    vec3 point = layerPoint(direction, a, b, c);
    int octaves = min(int(b.z + 0.5), uQuality == 1 ? 3 : 6);
    int warpOctaves = uQuality == 1 ? 2 : 3;
    vec3 warp = vec3(
        fbm(point + vec3(11.7, 3.1, 8.4), warpOctaves),
        fbm(point + vec3(37.1, 19.3, 5.2), warpOctaves),
        fbm(point + vec3(71.3, 7.8, 29.4), warpOctaves)
    ) - 0.5;
    float field = fbm(point + warp * b.y + vec3(c.w * uTimeSeconds), octaves);
    float billow = valueNoise3(point * 4.8 + warp * 1.5);
    field = clamp(field + (billow - 0.5) * 0.16, 0.0, 1.0);
    float dustField = fbm(point * 0.62 + warp * 0.35 + vec3(41.2, 17.8, 9.3), min(octaves, 3));
    float cloud = smoothstep(0.40, 0.68, field) * a.w;
    float filament = exp(-abs(field - 0.57) * 30.0) * smoothstep(0.43, 0.60, field);
    float darkDust = smoothstep(0.30, 0.66, dustField);
    float ridge = filament * mix(0.25, 1.0, darkDust);
    float alpha = clamp(cloud * 0.55 + ridge * 0.09, 0.0, 0.94) * b.x;
    alpha *= mix(0.70, 1.0, darkDust);
    vec3 body = mix(uPalette[1], uPalette[2], smoothstep(0.32, 0.66, field)) * d.x;
    vec3 accentBody = uPalette[4] * d.z * (0.45 + cloud * 0.55);
    body = mix(body, accentBody, smoothstep(0.42, 0.70, dustField) * 0.58);
    body += uPalette[3] * ridge * d.y * 1.35;
    body *= mix(0.05, 1.35, darkDust);
    float granulation = valueNoise3(point * 21.0 + warp * 2.0);
    body *= mix(0.35, 1.75, granulation);
    alpha *= mix(0.86, 1.08, granulation);
    return vec4(body * alpha * uNebulaIntensity * 2.8, clamp(alpha, 0.0, 0.97));
}

vec3 spiralGalaxy(vec3 direction) {
    if (uGalaxyA.w < 0.5) return vec3(0.0);
    float depthScale = 1.0 / max(uGalaxyB.x, 0.25);
    vec2 angles = cameraAngles() * uGalaxyB.y * uParallaxStrength / max(sqrt(uGalaxyB.x), 0.5);
    vec3 normal = rotateY(normalize(uGalaxyA.xyz), angles.x * 0.35);
    normal = normalize(normal + vec3(0.0, angles.y * 0.35, 0.0) + uGalaxyE.xyz * uTimeSeconds * depthScale);
    float facing = dot(direction, normal);
    if (facing <= 0.15) return vec3(0.0);
    vec3 right = normalize(cross(vec3(0.0, 1.0, 0.0), normal));
    vec3 up = normalize(cross(normal, right));
    vec2 point = vec2(dot(direction, right), dot(direction, up)) / facing;
    float roll = radians(uGalaxyC.x) + radians(uGalaxyD.z) * uTimeSeconds;
    float cr = cos(roll);
    float sr = sin(roll);
    point = mat2(cr, -sr, sr, cr) * point;
    point.y /= max(0.12, sin(radians(uGalaxyB.w)));
    point /= max(tan(radians(uGalaxyB.z) * 0.5), 0.001);
    float radius = length(point);
    if (radius > 1.35) return vec3(0.0);
    float angle = atan(point.y, point.x);
    float spiral = uGalaxyC.y * angle - uGalaxyC.z * log(radius + 0.075);
    float arms = pow(0.5 + 0.5 * cos(spiral), 5.0);
    float dustLane = pow(0.5 + 0.5 * cos(spiral + 0.64), 12.0);
    float envelope = 1.0 - smoothstep(0.72, 1.30, radius);
    float disk = exp(-radius * 2.6) * uGalaxyD.x * envelope;
    float core = exp(-radius * radius * 18.0) * uGalaxyC.w;
    vec3 seedPoint = vec3(uGalaxyD.w * 0.17 + uGalaxyE.xyz * uTimeSeconds);
    float detail = fbm(vec3(point * 7.0, 2.7) + seedPoint, uQuality == 1 ? 1 : 3);
    float clumps = fbm(vec3(point * 15.0, 5.3) + seedPoint, uQuality == 1 ? 1 : 3);
    float fine = valueNoise3(vec3(point * 85.0, 8.1) + seedPoint);
    float armLight = arms * exp(-radius * 1.55) * smoothstep(0.035, 0.14, radius)
        * envelope * mix(0.30, 1.65, clumps);
    float clusters = smoothstep(0.70, 0.93, fine) * armLight;
    float dust = dustLane * exp(-radius * 1.25) * uGalaxyD.y * mix(0.35, 1.25, clumps);
    vec3 color = uPalette[2] * disk * (0.50 + detail * 0.75);
    color += mix(uPalette[4], uPalette[3], detail) * armLight * (0.65 + detail * 0.85);
    color += uPalette[3] * (core * 2.1 + clusters * 2.4);
    color *= 1.0 - clamp(dust * 0.88, 0.0, 0.94);
    return color * 1.15;
}

vec3 starLayer(int index, vec3 direction) {
    vec4 a = uStarA[index];
    vec4 b = uStarB[index];
    if (b.w < 0.5 || a.x <= 0.0 || a.z <= 0.0) return vec3(0.0);
    vec2 angles = cameraAngles() * b.x * uParallaxStrength;
    vec3 point = rotateY(direction, angles.x);
    float pitchCos = cos(angles.y);
    float pitchSin = sin(angles.y);
    point = vec3(point.x, pitchCos * point.y - pitchSin * point.z, pitchSin * point.y + pitchCos * point.z);
    point = point / max(a.w, 0.25) + uStarC[index].xyz * uTimeSeconds;
    point = rotateY(point, radians(b.y) * uTimeSeconds);
    float cells = 19.0 + 15.0 / max(a.y, 0.25);
    point *= cells;
    vec3 cell = floor(point);
    vec3 local = fract(point);
    vec3 offset = vec3(b.z * 0.071, b.z * 0.113, b.z * 0.137);
    float presence = hash31(cell + offset);
    vec3 starPosition = vec3(0.25) + 0.5 * vec3(
        hash31(cell + offset + 11.3),
        hash31(cell + offset + 37.7),
        hash31(cell + offset + 73.1)
    );
    vec3 starDirection = normalize(cell + starPosition);
    vec3 sampleDirection = normalize(point);
    vec3 referenceUp = abs(starDirection.y) > 0.95 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    vec3 starRight = normalize(cross(referenceUp, starDirection));
    vec3 starUp = normalize(cross(starDirection, starRight));
    vec3 directionDelta = sampleDirection - starDirection;
    vec2 delta = vec2(dot(directionDelta, starRight), dot(directionDelta, starUp));
    float distanceToStar = length(directionDelta);
    float radius = mix(0.018, 0.075, clamp(a.y / 3.0, 0.0, 1.0)) / cells;
    float antialias = max(fwidth(distanceToStar), 0.00001);
    if (presence > a.x * 0.17) return vec3(0.0);
    float filteredRadius = max(radius, antialias * 0.75);
    float energy = clamp(radius * radius / max(filteredRadius * filteredRadius, 0.0000000001), 0.0, 1.0);
    float core = (1.0 - smoothstep(filteredRadius * 0.30, filteredRadius + antialias, distanceToStar)) * energy;
    float compactSupport = 1.0 - smoothstep(0.14 / cells, 0.22 / cells, distanceToStar);
    float glow = exp(-distanceToStar * distanceToStar / max(radius * radius * 5.0, 0.0000000001)) * 0.22 * compactSupport;
    float rays = 0.0;
    if (uQuality == 0 && a.y > 2.0) {
        float rayLength = min(radius * 4.5, 0.20 / cells);
        float horizontal = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.y)))
            * (1.0 - smoothstep(radius, rayLength, abs(delta.x)));
        float vertical = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.x)))
            * (1.0 - smoothstep(radius, rayLength, abs(delta.y)));
        rays = (horizontal + vertical) * 0.24 * compactSupport;
    }
    vec3 temperature = mix(uPalette[5], uPalette[6], hash31(cell + offset + 101.9));
    return temperature * (core + glow + rays) * a.z * uStarIntensity;
}

vec4 textureNebulaLayer(
    sampler2D layer,
    vec3 direction,
    vec3 center,
    float angularSize,
    float rotation,
    float opacity
) {
    vec3 normal = normalize(center);
    vec3 right = normalize(cross(vec3(0.0, 1.0, 0.0), normal));
    vec3 up = normalize(cross(normal, right));
    float facing = dot(direction, normal);
    if (facing <= 0.01) return vec4(0.0);
    vec2 point = vec2(dot(direction, right), dot(direction, up)) / facing;
    float c = cos(rotation);
    float s = sin(rotation);
    point = mat2(c, -s, s, c) * point;
    vec2 uv = point / angularSize + 0.5;
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) return vec4(0.0);
    vec4 nebula = texture(layer, uv);
    float edgeFade = 1.0 - smoothstep(0.30, 0.50, length(uv - 0.5));
    nebula.a *= edgeFade * opacity;
    return vec4(nebula.rgb * nebula.a, nebula.a);
}

vec3 over(vec3 background, vec4 layer) {
    return background * (1.0 - layer.a) + layer.rgb;
}

vec3 spatialDirection(vec3 direction, float depth, float rotation, vec3 drift) {
    vec3 point = direction + uCameraPosition * uParallaxStrength * 0.0008 / max(depth, 0.01);
    point = rotateY(point, radians(rotation) * uTimeSeconds);
    return normalize(point + drift * uTimeSeconds);
}

vec2 layeredUv(vec3 direction, int index) {
    vec4 a = uLayeredA[index];
    vec3 point = spatialDirection(direction, a.x, a.z, uLayeredB[index].xyz);
    return vec2(atan(point.z, point.x) / TAU + 0.5,
        0.5 - asin(clamp(point.y, -1.0, 1.0)) / PI);
}

vec4 layeredSample(sampler2D image, vec2 uv, float opacity, bool additive) {
    vec2 dx = dFdx(uv), dy = dFdy(uv);
    dx.x = mod(dx.x + 0.5, 1.0) - 0.5;
    dy.x = mod(dy.x + 0.5, 1.0) - 0.5;
    vec4 texel = textureGrad(image, uv, dx, dy);
    float alpha = clamp(texel.a * opacity, 0.0, 1.0);
    return vec4(texel.rgb * alpha, additive ? 0.0 : alpha);
}

vec4 sampleLayeredGalaxy(vec3 direction) {
    if (uGalaxyA.w < 0.5) return vec4(0.0);
    vec3 normal = spatialDirection(normalize(uGalaxyA.xyz), uGalaxyB.x, 0.0, uGalaxyE.xyz);
    float facing = dot(direction, normal);
    if (facing <= 0.01) return vec4(0.0);
    vec3 right = normalize(cross(vec3(0.0, 1.0, 0.0), normal));
    vec3 up = normalize(cross(normal, right));
    vec2 point = vec2(dot(direction, right), dot(direction, up)) / facing;
    float roll = radians(uGalaxyC.x) + radians(uGalaxyD.z) * uTimeSeconds;
    float c = cos(roll), s = sin(roll);
    point = mat2(c, -s, s, c) * point;
    point.y /= max(0.12, sin(radians(uGalaxyB.w)));
    vec2 uv = point / (2.0 * max(tan(radians(uGalaxyB.z) * 0.5), 0.001)) + 0.5;
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) return vec4(0.0);
    return layeredSample(uGalaxyTexture, uv, uGalaxyC.w, true);
}

vec3 spatialStarCell(
    vec3 cell,
    vec3 point,
    vec4 a,
    vec4 b,
    float cells,
    float radius,
    float nebulaPresence
) {
    vec3 offset = vec3(b.z * 0.071, b.z * 0.113, b.z * 0.137);
    float presence = hash31(cell + offset);
    vec3 starPosition = vec3(0.25) + 0.5 * vec3(
        hash31(cell + offset + 11.3),
        hash31(cell + offset + 37.7),
        hash31(cell + offset + 73.1)
    );
    vec3 localDelta = (point - cell - starPosition) / cells;
    float distanceToStar = length(localDelta);
    float antialias = max(length(fwidth(point)) / cells, 0.00001);
    if (presence > a.x * 0.17 * mix(0.025, 1.0, nebulaPresence)) return vec3(0.0);
    vec3 starDirection = normalize(cell + starPosition);
    vec3 referenceUp = abs(starDirection.y) > 0.95 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    vec3 starRight = normalize(cross(referenceUp, starDirection));
    vec3 starUp = normalize(cross(starDirection, starRight));
    vec2 delta = vec2(dot(localDelta, starRight), dot(localDelta, starUp));
    float filteredRadius = max(radius, antialias * 0.75);
    float energy = clamp(radius * radius / max(filteredRadius * filteredRadius, 0.0000000001), 0.0, 1.0);
    float core = (1.0 - smoothstep(filteredRadius * 0.30, filteredRadius + antialias, distanceToStar)) * energy;
    float compactSupport = 1.0 - smoothstep(0.14 / cells, 0.22 / cells, distanceToStar);
    float glow = exp(-distanceToStar * distanceToStar / max(radius * radius * 5.0, 0.0000000001))
        * 0.22 * compactSupport;
    float rays = 0.0;
    if (uQuality == 0 && a.y > 2.0) {
        float rayLength = min(radius * 4.5, 0.20 / cells);
        float horizontal = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.y)))
            * (1.0 - smoothstep(radius, rayLength, abs(delta.x)));
        float vertical = (1.0 - smoothstep(0.0, radius * 0.20 + antialias * 0.25, abs(delta.x)))
            * (1.0 - smoothstep(radius, rayLength, abs(delta.y)));
        rays = (horizontal + vertical) * 0.24 * compactSupport;
    }
    vec3 temperature = mix(uPalette[5], uPalette[6], hash31(cell + offset + 101.9));
    return temperature * (core + glow + rays) * a.z * uStarIntensity;
}

vec3 spatialStarLayer(int index, vec3 direction, float emissionAlpha) {
    vec4 a = uStarA[index];
    vec4 b = uStarB[index];
    if (b.w < 0.5 || a.x <= 0.0 || a.z <= 0.0) return vec3(0.0);
    vec3 point = spatialDirection(direction, a.w, b.y, uStarC[index].xyz);
    float cells = 19.0 + 15.0 / max(a.y, 0.25);
    point *= cells;
    vec3 baseCell = floor(point) + step(vec3(0.5), fract(point)) - 1.0;
    float radius = mix(0.018, 0.075, clamp(a.y / 3.0, 0.0, 1.0)) / cells;
    float nebulaPresence = smoothstep(0.025, 0.32, emissionAlpha);
    vec3 color = vec3(0.0);
    for (int z = 0; z <= 1; ++z) {
        for (int y = 0; y <= 1; ++y) {
            for (int x = 0; x <= 1; ++x) {
                vec3 cell = baseCell + vec3(float(x), float(y), float(z));
                color += spatialStarCell(cell, point, a, b, cells, radius, nebulaPresence);
            }
        }
    }
    return color;
}

vec3 layeredColor(vec3 direction) {
    vec3 color = uPalette[0];
    float emissionAlpha = layeredSample(uNebula0, layeredUv(direction, 1), 1.0, false).a;
    for (int orderIndex = 0; orderIndex < 8; ++orderIndex) {
        int id = uLayeredOrder[orderIndex];
        if (id == 0) {
            color = over(color, sampleLayeredGalaxy(direction));
        } else if (id >= 1 && id <= 3) {
            color += spatialStarLayer(id - 1, direction, emissionAlpha);
        } else if (id >= 4) {
            int index = id - 4;
            vec4 a = uLayeredA[index];
            if (a.w < 0.5) continue;
            vec2 uv = layeredUv(direction, index);
            bool additive = uLayeredB[index].w > 0.5;
            vec4 layer;
            if (index == 0) layer = layeredSample(uTexture, uv, a.y, additive);
            else if (index == 1) layer = layeredSample(uNebula0, uv, a.y, additive);
            else if (index == 2) layer = layeredSample(uNebula1, uv, a.y, additive);
            else layer = layeredSample(uNebula2, uv, a.y, additive);
            color = over(color, layer);
        }
    }
    return vec3(1.0) - exp(-color * 1.18);
}

void main() {
    vec4 nearPoint = uInverseViewProjection * vec4(vNdc, -1.0, 1.0);
    vec4 farPoint = uInverseViewProjection * vec4(vNdc, 1.0, 1.0);
    vec3 direction = normalize(farPoint.xyz / farPoint.w - nearPoint.xyz / nearPoint.w);
    direction = rotateY(direction, -uTimeSeconds * TAU / 2400.0);
    vec3 color;
    if (uMode == 1) {
        color = uPalette[0];
        color += spiralGalaxy(direction);
        for (int index = 0; index < 4; ++index) {
            if (index >= uNebulaCount) break;
            color = over(color, proceduralNebula(index, direction));
        }
        for (int index = 0; index < 3; ++index) {
            if (index >= uStarCount) break;
            color += starLayer(index, direction);
        }
        color = vec3(1.0) - exp(-color * 1.18);
    } else if (uMode == 2) {
        color = layeredColor(direction);
    } else {
        vec2 uv = vec2(atan(direction.z, direction.x) / (2.0 * PI) + 0.5,
                       0.5 - asin(clamp(direction.y, -1.0, 1.0)) / PI);
        vec2 uvDx = dFdx(uv);
        vec2 uvDy = dFdy(uv);
        uvDx.x = mod(uvDx.x + 0.5, 1.0) - 0.5;
        uvDy.x = mod(uvDy.x + 0.5, 1.0) - 0.5;
        color = textureGrad(uTexture, uv, uvDx, uvDy).rgb;
        vec4 cyan = textureNebulaLayer(
            uNebula0, direction, vec3(0.15, 0.05, -1.0), 0.85,
            uTimeSeconds * TAU / 720.0, 0.12
        ) * uNebulaEnabled.x;
        vec4 violet = textureNebulaLayer(
            uNebula1, direction, vec3(-0.70, 0.25, 0.65), 1.05,
            -uTimeSeconds * TAU / 1080.0, 0.10
        ) * uNebulaEnabled.y;
        color = over(over(color, cyan), violet);
    }
    float luminance = dot(color, vec3(0.2126, 0.7152, 0.0722));
    fragColor = vec4((luminance + (color - luminance) * uSaturation) * uBrightness, 1.0);
}
