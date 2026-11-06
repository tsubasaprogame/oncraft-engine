#version 330 core
uniform float uLayer;
uniform float uSize;
out vec4 fragColor;
vec3 hash33(vec3 p3) {
    p3 = fract(p3 * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yxz + 33.33);
    return fract((p3.xxy + p3.yxx) * p3.zyx);
}
float worleyTile(vec3 p, float F) {
    vec3 q = p * F;
    vec3 i = floor(q);
    vec3 f = fract(q);
    float d = 1.0;
    for (int x = -1; x <= 1; x++)
    for (int y = -1; y <= 1; y++)
    for (int z = -1; z <= 1; z++) {
        vec3 g = vec3(float(x), float(y), float(z));
        vec3 o = hash33(mod(i + g, F) + 13.7);
        vec3 r = g + o - f;
        d = min(d, dot(r, r));
    }
    return 1.0 - clamp(sqrt(d), 0.0, 1.0);
}
float gradTile(vec3 p, float F) {
    vec3 q = p * F;
    vec3 i = floor(q);
    vec3 f = fract(q);
    vec3 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
#define G(c) dot(hash33(mod(i + c, F)) * 2.0 - 1.0, f - c)
    float v000 = G(vec3(0.0, 0.0, 0.0)), v100 = G(vec3(1.0, 0.0, 0.0));
    float v010 = G(vec3(0.0, 1.0, 0.0)), v110 = G(vec3(1.0, 1.0, 0.0));
    float v001 = G(vec3(0.0, 0.0, 1.0)), v101 = G(vec3(1.0, 0.0, 1.0));
    float v011 = G(vec3(0.0, 1.0, 1.0)), v111 = G(vec3(1.0, 1.0, 1.0));
#undef G
    return mix(mix(mix(v000, v100, u.x), mix(v010, v110, u.x), u.y),
               mix(mix(v001, v101, u.x), mix(v011, v111, u.x), u.y), u.z);
}
float worleyFbm(vec3 p, float F) {
    return worleyTile(p, F) * 0.625 + worleyTile(p, F * 2.0) * 0.25 + worleyTile(p, F * 4.0) * 0.125;
}
void main() {
    vec3 p = vec3(gl_FragCoord.xy, uLayer + 0.5) / uSize;
    float perlin = gradTile(p, 4.0) + 0.5 * gradTile(p, 8.0) + 0.25 * gradTile(p, 16.0);
    perlin = clamp(0.5 + perlin * 0.75, 0.0, 1.0);
    float w1 = worleyFbm(p, 4.0);
    float pw = clamp((perlin - (w1 - 1.0)) / (2.0 - w1), 0.0, 1.0);
    float low = w1 * 0.625 + worleyFbm(p, 8.0) * 0.25 + worleyFbm(p, 16.0) * 0.125;
    fragColor = vec4(low, pw, 0.0, 1.0);
}
