#version 330 core
uniform vec3 uSeedOffset;
uniform float uWeatherTime;
uniform float uFaceSize;
uniform float uFace;
uniform float uCloudScale;
out vec4 fragColor;
vec3 hash33(vec3 p3) {
    p3 = fract(p3 * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yxz + 33.33);
    return fract((p3.xxy + p3.yxx) * p3.zyx) * 2.0 - 1.0;
}
float gnoise(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    vec3 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    float va = dot(hash33(i), f);
    float vb = dot(hash33(i + vec3(1,0,0)), f - vec3(1,0,0));
    float vc = dot(hash33(i + vec3(0,1,0)), f - vec3(0,1,0));
    float vd = dot(hash33(i + vec3(1,1,0)), f - vec3(1,1,0));
    float ve = dot(hash33(i + vec3(0,0,1)), f - vec3(0,0,1));
    float vf = dot(hash33(i + vec3(1,0,1)), f - vec3(1,0,1));
    float vg = dot(hash33(i + vec3(0,1,1)), f - vec3(0,1,1));
    float vh = dot(hash33(i + vec3(1,1,1)), f - vec3(1,1,1));
    return mix(mix(mix(va, vb, u.x), mix(vc, vd, u.x), u.y),
               mix(mix(ve, vf, u.x), mix(vg, vh, u.x), u.y), u.z);
}
const mat3 OCT_ROT = mat3(0.00,0.80,0.60, -0.80,0.36,-0.48, -0.60,-0.48,0.64);
float fbmN(vec3 p, int oct) {
    float s = 0.0, a = 0.5, n = 0.0;
    for (int i = 0; i < 6; i++) {
        if (i >= oct) break;
        s += a * gnoise(p);
        n += a;
        a *= 0.52;
        p = OCT_ROT * p * 2.03;
    }
    return s / n;
}
float weatherField(vec3 p, float t, vec3 e) {
    vec3 q = vec3(fbmN(p * 0.55 + e * t, 3),
                  fbmN(p * 0.55 + vec3(5.2,1.3,0.0) - e * t, 3),
                  fbmN(p * 0.55 + vec3(2.8,7.7,0.0) + e * (t * 0.7), 3));
    vec3 pw = p + q * 3.2;
    float f = fbmN(pw + e * (t * 0.3), 6);
    float fb = 1.0 - abs(fbmN(pw * 0.7 + vec3(19.1,7.3,3.9) - e * (t * 0.2), 5)) * 5.5;
    return 0.47 + f * 1.6 + max(fb, 0.0) * 0.2;
}
vec3 faceDir(float face, vec2 st) {
    if (face < 0.5) return vec3(1.0, -st.y, -st.x);
    if (face < 1.5) return vec3(-1.0, -st.y, st.x);
    if (face < 2.5) return vec3(st.x, 1.0, st.y);
    if (face < 3.5) return vec3(st.x, -1.0, -st.y);
    if (face < 4.5) return vec3(st.x, -st.y, 1.0);
    return vec3(-st.x, -st.y, -1.0);
}
void main() {
    vec2 st = gl_FragCoord.xy / uFaceSize * 2.0 - 1.0;
    vec3 d = normalize(faceDir(uFace, st));
    vec3 p = d * uCloudScale * vec3(1.0,1.7,1.0) + uSeedOffset * 0.37;
    float v = weatherField(p, uWeatherTime, vec3(0.0,0.0,1.0));
    float lat = asin(clamp(d.y, -1.0, 1.0));
    v += cos(lat * 6.0) * 0.05;
    float type = clamp(0.45 + gnoise(p * 1.6 + 31.0) * 1.3 + (1.0 - abs(d.y)) * 0.25 - 0.12, 0.0, 1.0);
    fragColor = vec4(clamp(v, 0.0, 1.0), type, 0.0, 1.0);
}
