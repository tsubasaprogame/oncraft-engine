#version 330 core
in vec3 vNormal;
in vec2 vUv;
uniform sampler2D uBaseColor;
uniform sampler2D uNight;
uniform bool uHasBaseColor;
uniform bool uHasNight;
uniform vec4 uBaseColorFactor;
uniform float uAlphaCutoff;
uniform int uAlphaMode;
uniform vec3 uLightDirection;
uniform vec3 uNightWarm;
out vec4 fragColor;
void main() {
    vec4 base = uBaseColorFactor;
    if (uHasBaseColor) base *= texture(uBaseColor, vUv);
    if (uAlphaMode == 1 && base.a < uAlphaCutoff) discard;
    vec3 normal = normalize(vNormal);
    float dotNormalSun = dot(normal, normalize(-uLightDirection));
    float diffuse = max(dotNormalSun, 0.0);
    vec3 daylight = base.rgb * (0.08 + 0.92 * diffuse);
    float uNightAmount = smoothstep(-0.12, 0.18, -dotNormalSun);
    float cityMask = uHasNight ? texture(uNight, vUv).r : 0.0;
    vec3 cities = uNightWarm * cityMask * uNightAmount * 2.2;
    vec3 color = uAlphaMode == 2 ? base.rgb * (0.08 + 0.92 * diffuse) : daylight;
    fragColor = vec4(color + cities * base.a, base.a);
}
