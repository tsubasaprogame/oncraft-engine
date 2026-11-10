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
uniform vec3 uCameraPosition;
uniform float uSkySeed;
uniform float uStarIntensity;
uniform float uParallaxStrength;
uniform vec3 uPalette[7];
uniform vec4 uLayeredA[4];
uniform vec4 uLayeredB[4];
uniform int uLayeredOrder[8];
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
    if (uMode == 2) {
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
