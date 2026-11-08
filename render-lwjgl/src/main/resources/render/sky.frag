#version 330 core
in vec2 vNdc;
uniform mat4 uInverseViewProjection;
uniform sampler2D uTexture;
uniform sampler2D uNebula0;
uniform sampler2D uNebula1;
uniform vec2 uNebulaEnabled;
uniform float uBrightness;
uniform float uSaturation;
uniform float uTimeSeconds;
uniform int uMode;
uniform int uQuality;
uniform vec3 uViewForward;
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

float hash31(vec3 point) {
    return fract(sin(dot(point, vec3(127.1, 311.7, 74.7)) + uSkySeed * 0.013) * 43758.5453123);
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
        amplitude *= 0.5;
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
    float cloud = smoothstep(0.38, 0.69, field) * a.w;
    float ridge = pow(smoothstep(0.51, 0.72, field), 2.4);
    float darkDust = smoothstep(0.28, 0.61, field);
    float alpha = clamp(cloud * 0.48 + ridge * 0.66, 0.0, 0.96) * b.x;
    alpha *= mix(0.24, 1.0, darkDust);
    vec3 body = mix(uPalette[1], uPalette[2], smoothstep(0.31, 0.68, field));
    body *= d.x;
    body += uPalette[4] * cloud * d.z * 0.38;
    body += uPalette[3] * ridge * d.y * 1.35;
    body *= mix(0.20, 1.0, darkDust);
    return vec4(body * alpha * uNebulaIntensity, clamp(alpha * uNebulaIntensity, 0.0, 0.97));
}

vec3 spiralGalaxy(vec3 direction) {
    if (uGalaxyA.w < 0.5) return vec3(0.0);
    vec3 normal = normalize(uGalaxyA.xyz);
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
    float dustLane = pow(0.5 + 0.5 * cos(spiral + 0.72), 9.0);
    float envelope = 1.0 - smoothstep(0.72, 1.30, radius);
    float disk = exp(-radius * 3.4) * uGalaxyD.x * envelope;
    float core = exp(-radius * radius * 25.0) * uGalaxyC.w;
    float armLight = arms * exp(-radius * 2.15) * smoothstep(0.035, 0.16, radius) * envelope;
    vec3 seedPoint = vec3(uGalaxyD.w * 0.17 + uGalaxyE.xyz * uTimeSeconds);
    float detail = fbm(vec3(point * 7.0, 2.7) + seedPoint, uQuality == 1 ? 1 : 3);
    float clusters = pow(valueNoise3(vec3(point * 36.0, 8.1) + seedPoint), 13.0) * armLight;
    float dust = dustLane * exp(-radius * 1.8) * uGalaxyD.y * mix(0.55, 1.0, detail);
    vec3 color = uPalette[2] * disk * (0.38 + detail * 0.48);
    color += mix(uPalette[4], uPalette[3], detail) * armLight * (0.62 + detail * 0.72);
    color += uPalette[3] * (core * 1.45 + clusters * 3.0);
    color *= 1.0 - clamp(dust * 0.74, 0.0, 0.88);
    return color * 0.74;
}

vec3 starLayer(int index, vec3 direction) {
    vec4 a = uStarA[index];
    vec4 b = uStarB[index];
    if (b.w < 0.5 || a.x <= 0.0 || a.z <= 0.0) return vec3(0.0);
    vec4 pseudoNebula = vec4(a.w, b.x, 1.0, 0.0);
    vec4 motion = vec4(0.0, 0.0, 0.0, b.y);
    vec3 point = layerPoint(direction, pseudoNebula, motion, uStarC[index]);
    float cells = 19.0 + 15.0 / max(a.y, 0.25);
    point *= cells;
    vec3 cell = floor(point);
    vec3 local = fract(point);
    vec3 offset = vec3(b.z * 0.071, b.z * 0.113, b.z * 0.137);
    float presence = hash31(cell + offset);
    if (presence > a.x * 0.17) return vec3(0.0);
    vec3 starPosition = vec3(
        hash31(cell + offset + 11.3),
        hash31(cell + offset + 37.7),
        hash31(cell + offset + 73.1)
    );
    vec3 delta = local - starPosition;
    float distanceToStar = length(delta);
    float radius = mix(0.025, 0.115, clamp(a.y / 3.0, 0.0, 1.0));
    float antialias = max(fwidth(distanceToStar), 0.004);
    float core = 1.0 - smoothstep(radius * 0.30, radius + antialias, distanceToStar);
    float glow = exp(-distanceToStar * distanceToStar / max(radius * radius * 5.0, 0.0001)) * 0.32;
    vec3 edge = min(local, 1.0 - local);
    float boundaryFade = smoothstep(0.0, 0.09, min(edge.x, min(edge.y, edge.z)));
    float rays = 0.0;
    if (uQuality == 0 && a.y > 2.0) {
        float horizontal = (1.0 - smoothstep(0.0, radius * 0.20, abs(delta.y)))
            * (1.0 - smoothstep(radius, radius * 4.5, abs(delta.x)));
        float vertical = (1.0 - smoothstep(0.0, radius * 0.20, abs(delta.x)))
            * (1.0 - smoothstep(radius, radius * 4.5, abs(delta.y)));
        rays = (horizontal + vertical) * 0.24;
    }
    vec3 temperature = mix(uPalette[5], uPalette[6], hash31(cell + offset + 101.9));
    return temperature * (core + glow + rays) * a.z * uStarIntensity * boundaryFade;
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
