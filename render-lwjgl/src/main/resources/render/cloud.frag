#version 330 core
#define CLOUD_PLANET 1
#define PI 3.141592653589793
in vec3 vLocalPos;
uniform highp sampler3D uCloudNoise;
uniform highp sampler3D uCloudErosion;
uniform samplerCube uWeatherMap;
uniform samplerCube uWeatherMapNext;
uniform vec3 uCameraLocal;
uniform float uWeatherBlend;
uniform float uCloudShapeFreq;
uniform float uCloudDetailFreq;
uniform float uCloudCellFreq;
uniform vec3 uCloudWind;
uniform vec3 uCloudVariationOffset;
uniform float uCloudNoiseType;
uniform float uCloudCoverage;
uniform float uCloudSoftness;
uniform float uCloudDensity;
uniform float uCloudDetail;
uniform float uCloudTowering;
uniform float uCloudShear;
uniform float uCloudBottom = 1.008;
uniform float uCloudTop = 1.033;
uniform float uCloudSilver;
uniform vec3 uCloudColor;
uniform vec3 uCloudSkyTint;
uniform float uCloudSteps;
uniform float uExposure;
uniform vec3 uSunDir;
uniform vec3 uSunLight;
uniform vec3 uSkyTop;
uniform vec3 uSkyBottom;
uniform vec2 uCloudRotCS;
uniform float uGroundRadius;
out vec4 fragColor;

float sat(float x) { return clamp(x, 0.0, 1.0); }
vec3 srgbToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }
float remap(float v, float a, float b, float c, float d) {
    return c + (v - a) / max(b - a, 1e-5) * (d - c);
}
float phaseHG(float mu, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (4.0 * PI * pow(max(1.0 + g2 - 2.0 * g * mu, 1e-4), 1.5));
}
vec3 aces(vec3 x) {
    const float a = 2.51, b = 0.03, c = 2.43, d = 0.59, e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}
vec3 linearToSrgb(vec3 c) {
    return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}
vec2 raySphere(vec3 ro, vec3 rd, float r) {
    float b = dot(ro, rd);
    float eyeRadius = length(ro);
    float c = (eyeRadius - r) * (eyeRadius + r);
    float h = b * b - c;
    if (h < 0.0) return vec2(1e20, -1e20);
    h = sqrt(h);
    float q = -b - (b < 0.0 ? -h : h);
    float other = abs(q) > 1e-20 ? c / q : -b;
    return vec2(min(q, other), max(q, other));
}
float cloudCover(vec4 w) {
    float cut = 1.0 - uCloudCoverage;
    float soft = max(uCloudSoftness, 0.01);
    return smoothstep(cut - soft * 0.15, cut + soft + 0.05, w.r);
}
vec4 cloudGradient(float type, float cov) {
    float tt = sat(type * (0.4 + 1.2 * uCloudTowering));
    float top = mix(0.3, 1.0, sat(tt * 0.75 + cov * 0.45));
    if (uCloudNoiseType > 1.5) top *= 0.6;
    else if (uCloudNoiseType > 0.5) top = mix(top, 1.0, 0.25);
    return vec4(0.0, 0.07, top * mix(0.3, 0.15, tt), top);
}
vec4 cloudColumnGradient(vec4 w) {
    vec4 g = cloudGradient(w.y, w.x);
    float tt = sat(w.y * (0.4 + 1.2 * uCloudTowering));
    g.w = min(g.w * mix(1.0, mix(0.62, 1.18, w.w), 0.3 + 0.7 * tt), 1.0);
    g.z = min(g.z, g.w * 0.8);
    return g;
}
vec3 cloudRotate(vec3 d) {
    return vec3(d.x * uCloudRotCS.x - d.z * uCloudRotCS.y, d.y,
                d.x * uCloudRotCS.y + d.z * uCloudRotCS.x);
}
vec3 shearOffset(vec3 d, float hf) {
    float lat = abs(d.y);
    float s = mix(-1.0, 1.0, smoothstep(0.42, 0.58, lat)) * (1.0 - smoothstep(0.85, 0.97, lat));
    return vec3(-d.z, 0.0, d.x) * (s * uCloudShear * hf);
}
vec4 weatherRotated(vec3 dr) {
    return mix(textureLod(uWeatherMap, dr, 0.0), textureLod(uWeatherMapNext, dr, 0.0), uWeatherBlend);
}
vec3 cloudUp(vec3 p) { return normalize(p); }
float heightFrac(vec3 p) { return (length(p) - uCloudBottom) / (uCloudTop - uCloudBottom); }
vec4 cloudWeather(vec3 p, float hf) {
    vec3 d = normalize(p);
    vec4 w = weatherRotated(cloudRotate(d + shearOffset(d, hf)));
    return vec4(cloudCover(w), w.g, 0.0, -1.0);
}
vec4 cloudWeatherLight(vec3 p, float hf) {
    vec4 w = cloudWeather(p, hf);
    w.w = 0.5;
    return w;
}
vec3 billowPos(vec3 p, float hf) {
    float r = length(p);
    vec3 d = p / r;
    return cloudRotate(d + shearOffset(d, 0.3) * hf) * r;
}
float columnNoise(vec3 p, float hf) {
    vec3 d = normalize(p);
    return textureLod(uCloudNoise, cloudRotate(d + shearOffset(d, hf)) * uCloudBottom * uCloudCellFreq
        + uCloudWind * 0.2 + uCloudVariationOffset, 0.0).r;
}
vec3 sunIrradiance(vec3 p) {
    float r = length(p);
    float mu = dot(p / r, uSunDir);
    float muH = -sqrt(max(1.0 - (uGroundRadius * uGroundRadius) / (r * r), 0.0));
    float lit = smoothstep(muH - 0.035, muH + 0.012, mu);
    float air = min(1.0 / max(mu - muH + 0.02, 0.02), 25.0);
    return uSunLight * lit * exp(-vec3(0.06,0.14,0.32) * air * 0.35);
}
vec3 skyIrradiance(vec3 p, float hf) {
    float mu = dot(normalize(p), uSunDir);
    float day = smoothstep(-0.22, 0.35, mu);
    return mix(uSkyBottom, uSkyTop, sat(hf)) * day + vec3(0.004,0.005,0.008) * 6.0;
}
#define TOP_JITTER 0.09
float cloudShape(vec3 pr, float hf, vec4 g, float cov, float detail) {
    if (hf <= 0.0 || hf >= 1.0 || hf >= g.w + 1.1 * TOP_JITTER) return 0.0;
    vec3 noisePoint = pr * uCloudShapeFreq + uCloudWind * 0.35 + uCloudVariationOffset;
    if (uCloudNoiseType > 1.5) noisePoint *= vec3(0.55,1.7,1.4);
    else if (uCloudNoiseType > 0.5) noisePoint *= 0.75;
    vec2 n = textureLod(uCloudNoise, noisePoint, 0.0).rg;
    float hTop = hf + (n.x - 0.55) * (2.0 * TOP_JITTER);
    float prof = smoothstep(g.x, max(g.y, 0.12), hf) * (1.0 - smoothstep(max(g.z, g.w * 0.4), g.w, hTop));
    if (prof <= 0.0) return 0.0;
    float base = sat(remap(n.y, mix(0.24, 0.38, n.x), 0.82, 0.0, 1.0));
    if (uCloudNoiseType > 1.5) base = pow(base, 1.35);
    else if (uCloudNoiseType > 0.5) base = mix(base, 0.35 + 0.65 * smoothstep(0.25, 0.75, n.x), 0.55);
    float dens = sat(remap(base * prof, 1.0 - cov, 1.0, 0.0, 1.0)) * cov;
    if (uCloudNoiseType > 1.5) dens *= 0.62;
    if (detail <= 0.0 || dens <= 0.0) return dens;
    float hfb = textureLod(uCloudErosion, pr * uCloudDetailFreq + uCloudWind + uCloudVariationOffset, 0.0).r;
    float m = mix(hfb, 1.0 - hfb, sat(hf * 4.0));
    return sat(remap(dens, m * 0.8 * uCloudDetail * detail, 1.0, 0.0, 1.0));
}
float cloudDensityAt(vec3 p, float detail) {
    float hf = heightFrac(p);
    if (hf <= 0.0 || hf >= 1.0) return 0.0;
    vec4 w = cloudWeather(p, hf);
    if (w.x <= 0.01) return 0.0;
    w.w = columnNoise(p, hf);
    return cloudShape(billowPos(p, hf), hf, cloudColumnGradient(w), w.x, detail);
}
void main() {
    vec3 ro = uCameraLocal;
    vec3 rd = normalize(vLocalPos - uCameraLocal);
    float thick = uCloudTop - uCloudBottom;
    float t0 = 0.0, t1 = -1.0;
    float camR = length(ro);
    vec2 tOut = raySphere(ro, rd, uCloudTop);
    vec2 tIn = raySphere(ro, rd, uCloudBottom);
    bool hitsIn = tIn.x < tIn.y && tIn.x > 0.0;
    if (tOut.x < tOut.y && tOut.y > 0.0) {
        if (camR > uCloudTop) { t0 = tOut.x; t1 = hitsIn ? tIn.x : tOut.y; }
        else if (camR > uCloudBottom) { t0 = 0.0; t1 = hitsIn ? tIn.x : tOut.y; }
        else { t0 = tIn.y; t1 = tOut.y; }
    }
    vec2 tg = raySphere(ro, rd, uGroundRadius);
    if (tg.x < tg.y && tg.x > 0.0) t1 = min(t1, tg.x);
    if (t1 <= t0) discard;
    float steps = clamp(uCloudSteps, 12.0, 128.0);
    float segLen = t1 - t0;
    float T = 1.0;
    vec3 L = vec3(0.0);
    float sigma = 14.0 / thick * uCloudDensity;
    float cosT = dot(rd, uSunDir);
    vec3 tint = srgbToLinear(uCloudColor);
    vec3 ambTint = srgbToLinear(uCloudSkyTint);
    vec3 msPh = vec3(mix(phaseHG(cosT,0.7), phaseHG(cosT,-0.25),0.4) + phaseHG(cosT,0.88) * 0.3 * uCloudSilver,
                     mix(phaseHG(cosT,0.35), phaseHG(cosT,-0.125),0.4) * 0.5,
                     mix(phaseHG(cosT,0.175), phaseHG(cosT,-0.0625),0.4) * 0.25);
    float powderView = 1.0 - 0.7 * sat(cosT);
    for (int i = 0; i < 128; i++) {
        float intervalStart = t0 + segLen * float(i) / steps;
        if (float(i) >= steps || T < 0.01) break;
        float ds = segLen / steps;
        float t = intervalStart + ds * 0.5;
        vec3 p = ro + rd * t;
        float hf = heightFrac(p);
        if (hf > 0.0 && hf < 1.0) {
            vec4 w = cloudWeather(p, hf);
            float dens = 0.0;
            vec4 g = vec4(0.0);
            if (w.x > 0.01) {
                w.w = columnNoise(p, hf);
                g = cloudColumnGradient(w);
                float detailW = sat(2.0 - ds * uCloudDetailFreq * 4.0);
                vec3 offset = rd * (ds * 0.288675);
                dens = 0.5 * (cloudDensityAt(p - offset, detailW) + cloudDensityAt(p + offset, detailW));
            }
            if (dens > 0.003) {
                float odL = 0.0;
                float ls = thick * 0.06;
                vec3 lp = p;
                for (int j = 0; j < 5; j++) {
                    lp += uSunDir * ls;
                    float hj = heightFrac(lp);
                    if (hj > 0.0 && hj < 1.0) {
                        vec4 wl = cloudWeatherLight(lp, hj);
                        wl.w = columnNoise(lp, hj);
                        if (wl.x > 0.01) odL += cloudShape(billowPos(lp,hj), hj, cloudColumnGradient(wl), wl.x, j < 2 ? 1.0 : 0.0) * ls;
                    }
                    ls *= 1.6;
                }
                odL *= sigma;
                float ms = dot(msPh, exp(-odL * vec3(1.0,0.55,0.3025)));
                float powder = 1.0 - exp(-dens * sigma * thick * 0.15);
                vec3 up = cloudUp(p);
                vec3 sunC = sunIrradiance(p);
                float skyVis = mix(0.4, 1.0, sat(hf / max(g.w, 0.05)));
                vec3 amb = skyIrradiance(p, hf) / PI * skyVis * ambTint;
                vec3 bounce = sunC * (max(dot(up,uSunDir),0.0) * 0.05 * (1.0 - hf));
                vec3 S = (sunC * ms * mix(1.0, mix(0.45,1.0,powder), powderView) * 2.8 + amb * 1.1 + bounce) * tint;
                float Tr = exp(-dens * sigma * ds);
                L += T * S * (1.0 - Tr);
                T *= Tr;
            }
        }
    }
    float alpha = 1.0 - T;
    if (alpha < 0.003) discard;
    vec3 col = aces(L / alpha * uExposure * 0.85);
    fragColor = vec4(linearToSrgb(col), alpha);
}
