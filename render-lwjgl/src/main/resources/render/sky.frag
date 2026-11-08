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
out vec4 fragColor;
const float PI = 3.141592653589793;
const float TAU = 6.283185307179586;

vec3 rotateY(vec3 value, float angle) {
    float c = cos(angle);
    float s = sin(angle);
    return vec3(c * value.x + s * value.z, value.y, -s * value.x + c * value.z);
}

vec4 nebulaLayer(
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
    vec2 uv = vec2(atan(direction.z, direction.x) / (2.0 * PI) + 0.5,
                   0.5 - asin(clamp(direction.y, -1.0, 1.0)) / PI);
    vec2 uvDx = dFdx(uv);
    vec2 uvDy = dFdy(uv);
    uvDx.x = mod(uvDx.x + 0.5, 1.0) - 0.5;
    uvDy.x = mod(uvDy.x + 0.5, 1.0) - 0.5;
    vec3 color = textureGrad(uTexture, uv, uvDx, uvDy).rgb;
    vec4 cyan = nebulaLayer(
        uNebula0, direction, vec3(0.15, 0.05, -1.0), 0.85,
        uTimeSeconds * TAU / 720.0, 0.12
    ) * uNebulaEnabled.x;
    vec4 violet = nebulaLayer(
        uNebula1, direction, vec3(-0.70, 0.25, 0.65), 1.05,
        -uTimeSeconds * TAU / 1080.0, 0.10
    ) * uNebulaEnabled.y;
    color = over(over(color, cyan), violet);
    float luminance = dot(color, vec3(0.2126, 0.7152, 0.0722));
    fragColor = vec4((luminance + (color - luminance) * uSaturation) * uBrightness, 1.0);
}
