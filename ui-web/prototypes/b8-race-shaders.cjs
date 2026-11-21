(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8RaceShaders = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const VERTEX_SOURCE = `#version 300 es
precision highp float;
out vec2 vUv;
void main() {
  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  vUv = p;
  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}`

  const FRAGMENT_SOURCE = `#version 300 es
precision highp float;
precision highp int;
in vec2 vUv;
out vec4 outColor;
uniform vec4 uRect;
uniform vec2 uResolution;
uniform float uDpr;
uniform float uTime;
uniform vec3 uAccent;
uniform float uPhase;
uniform float uIntensity;
uniform vec2 uState;
uniform float uEventAge;
uniform int uKind;
uniform int uEffect;
uniform vec4 uConnector[2];
uniform vec3 uSteel;
uniform vec3 uBrass;
uniform vec3 uPointer;

float roundedBox(vec2 p, vec2 b, float r) {
  vec2 q = abs(p) - b + vec2(r);
  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}
float segmentDistance(vec2 p, vec2 a, vec2 b) {
  vec2 pa = p - a, ba = b - a;
  float h = clamp(dot(pa, ba) / max(dot(ba, ba), 0.001), 0.0, 1.0);
  return length(pa - ba * h);
}
float frameMask(vec2 p) {
  vec2 halfSize = uRect.zw * 0.5;
  float outer = 1.0 - smoothstep(0.0, 1.0, roundedBox(p - halfSize, halfSize - vec2(1.0), 5.0));
  float inner = 1.0 - smoothstep(0.0, 1.0, roundedBox(p - halfSize, halfSize - vec2(6.0), 3.0));
  float border = max(outer - inner, 0.0);
  vec2 q = min(p, uRect.zw - p);
  float corners = 1.0 - smoothstep(7.0, 10.0, max(q.x, q.y));
  float fasteners = 1.0 - smoothstep(1.2, 2.2, length(q - vec2(5.0)));
  float seams = step(0.94, fract((p.x + p.y) / 40.0)) * border * 0.45;
  return clamp(border + corners * 0.7 + fasteners * 0.6 + seams, 0.0, 1.0);
}
vec2 connectorField(vec2 page) {
  vec2 a = uConnector[0].xy, b = uConnector[0].zw;
  vec2 c = uConnector[1].xy, d = uConnector[1].zw;
  vec2 previous = a;
  float best = 100000.0, progress = 0.0;
  for (int i = 1; i <= 12; i++) {
    float t = float(i) / 12.0, s = 1.0 - t;
    vec2 point = s*s*s*a + 3.0*s*s*t*b + 3.0*s*t*t*c + t*t*t*d;
    float distance = segmentDistance(page, previous, point);
    if (distance < best) { best = distance; progress = t; }
    previous = point;
  }
  return vec2(best, progress);
}
float humanMaterial(vec2 p, float t, float phase) {
  float scan = pow(max(0.0, sin((p.y * 36.0 - t * 3.0 + phase) * 6.28318)), 18.0);
  float data = step(0.82, fract(p.x * 7.0 - t * 0.7 + phase));
  return 0.16 + scan * 0.52 + data * 0.18;
}
float reglaneMaterial(vec2 p, float t, float phase) {
  float ink = pow(max(0.0, sin((p.x - t * 0.12 + phase) * 6.28318)), 10.0);
  float seal = 0.5 + 0.5 * sin(t * 1.2 + phase * 6.28318);
  return 0.20 + ink * 0.48 + seal * 0.08;
}
float ksiMaterial(vec2 p, float t, float phase) {
  float flow = sin(p.x * 15.0 + sin(p.y * 9.0 + t) - t * 2.0 + phase * 6.28318);
  float drop = pow(max(0.0, sin((p.x - t * 0.55 + phase) * 6.28318)), 14.0);
  return 0.24 + flow * 0.10 + drop * 0.48;
}
float mornMaterial(vec2 p, float t, float phase) {
  float breath = 0.5 + 0.5 * sin(t * 0.65 + phase * 6.28318);
  float vein = pow(abs(sin(p.x * 19.0 + sin(p.y * 12.0 + t * 0.4))), 20.0);
  return 0.16 + breath * 0.16 + vein * 0.28;
}
float tikhieMaterial(vec2 p, float t, float phase) {
  float air = sin(p.x * 11.0 + p.y * 7.0 - t * 1.4 + phase * 6.28318);
  float vortex = sin(atan(p.y - 0.5, p.x - 0.5) * 3.0 + t * 1.8);
  return 0.13 + air * 0.07 + vortex * 0.06;
}
vec4 kovanyeMaterial(vec2 p, vec2 uv, float mask, float flow) {
  float age = max(uEventAge, 0.0);
  float eventActive = 1.0 - step(1.8, age);
  float strike = eventActive * exp(-age * 3.4);
  float cooling = eventActive * (1.0 - smoothstep(0.35, 1.8, age));
  vec2 pointerDelta = (uv - uPointer.xy) * uRect.zw;
  float pointerDistance2 = dot(pointerDelta, pointerDelta);
  float hoverHeat = uPointer.z * uState.x * exp(-pointerDistance2 / 900.0);
  float strikeFocus = exp(-pointerDistance2 / 2400.0);
  float coolingFocus = exp(-pointerDistance2 / 4200.0);
  float ambient = 0.07 + 0.035 * sin((flow - uTime * 0.09 + uPhase) * 6.28318);
  float heat = clamp(ambient + hoverHeat * 0.85 + cooling * 0.58 * coolingFocus + strike * 0.42 * strikeFocus, 0.0, 1.0);
  float directional = 0.5 + 0.5 * sin((uv.x * 0.8 + uv.y * 0.2) * 3.14159);
  float reflection = pow(max(0.0, sin((uv.x - uTime * 0.075 + uPhase) * 6.28318)), 18.0);
  float brushed = 0.5 + 0.5 * sin(p.x * 2.3 + p.y * 0.17);
  vec3 steel = uSteel * (0.68 + directional * 0.25 + brushed * 0.035) + vec3(reflection * 0.22);
  float brassMask = 0.18 + 0.32 * pow(abs(uv.y - 0.5) * 2.0, 2.0);
  vec3 metal = mix(steel, uBrass, brassMask);
  vec3 emissive = mix(vec3(0.12, 0.018, 0.006), uAccent * 1.35, clamp(heat * 1.4, 0.0, 1.0));
  vec3 color = mix(metal, emissive, clamp(heat * 0.82, 0.0, 0.88));
  float alpha = mask * (0.55 + reflection * 0.42 + heat * 0.8) * uIntensity * (1.0 + uState.y * 0.25);
  return vec4(color, clamp(alpha, 0.0, 0.42));
}
vec4 kovanyeConnector(vec2 field, vec2 page, float mask) {
  float age = max(uEventAge, 0.0);
  float eventActive = 1.0 - step(1.8, age);
  float progress = clamp(age / 0.72, 0.0, 1.0);
  float head = eventActive * pow(max(0.0, 1.0 - abs(field.y - progress) * 12.0), 3.0);
  float trail = eventActive * step(field.y, progress) * (1.0 - smoothstep(0.0, 0.3, progress - field.y));
  float target = length(page - uConnector[1].zw);
  float arrival = eventActive * smoothstep(0.42, 0.72, age) * (1.0 - smoothstep(0.72, 1.8, age));
  float targetGlow = exp(-target * target / 420.0) * arrival;
  float ambient = 0.08 + 0.04 * sin((field.y - uTime * 0.1 + uPhase) * 6.28318);
  float heat = clamp(ambient + head + trail * 0.35 + targetGlow * 0.8, 0.0, 1.0);
  vec2 cell = floor(page / 7.0);
  float random = fract(sin(dot(cell, vec2(12.9898, 78.233))) * 43758.5453);
  float spark = step(0.985, random) * arrival * (1.0 - smoothstep(6.0, 30.0, target));
  vec3 metal = mix(uSteel * 0.8, uBrass, 0.28);
  vec3 hot = mix(vec3(0.16, 0.025, 0.008), uAccent * 1.45, clamp(heat * 1.35, 0.0, 1.0));
  vec3 color = mix(metal, hot, clamp(heat * 0.9 + spark * 0.4, 0.0, 1.0));
  float alpha = mask * (0.5 + heat * 1.1) * uIntensity + targetGlow * 0.16 + spark * 0.22;
  return vec4(color, clamp(alpha, 0.0, 0.48));
}
float classicMaterial(vec2 p, float t, float phase) {
  return 0.15 + pow(max(0.0, sin((p.y - t * 0.08 + phase) * 6.28318)), 22.0) * 0.24;
}
float racialConnector(int effect, vec2 field, vec2 page, float t, float phase) {
  float cycle = fract(t * 0.7 + phase);
  float head = pow(max(0.0, 1.0 - abs(field.y - cycle)), 12.0);
  vec2 targetDelta = page - uConnector[1].zw;
  float target = length(targetDelta);
  float seal = 1.0 - smoothstep(7.0, 10.0, abs(target - 8.0));
  if (effect == 0) {
    float bits = step(0.55, fract(field.y * 18.0 - t * 4.0 + phase));
    return 0.16 + bits * 0.24 + head * 0.55;
  }
  if (effect == 1) {
    float written = step(field.y, fract(t * 0.22 + phase));
    return 0.10 + written * 0.34 + seal * (0.24 + 0.06 * sin(t * 1.2));
  }
  if (effect == 2) {
    float drops = pow(max(0.0, sin((field.y - t * 0.55 + phase) * 18.8495)), 10.0);
    float drip = (1.0 - smoothstep(0.0, 14.0, target)) * (0.5 + 0.5 * sin(t * 2.0));
    return 0.18 + drops * 0.58 + drip * 0.22;
  }
  if (effect == 3) {
    float nodes = pow(max(0.0, sin((field.y * 5.0 - t * 0.8 + phase) * 6.28318)), 12.0);
    float bud = (1.0 - smoothstep(3.0, 12.0, target)) * (0.5 + 0.5 * sin(t * 0.65));
    return 0.12 + nodes * 0.48 + bud * 0.28;
  }
  if (effect == 4) {
    float angle = atan(targetDelta.y, targetDelta.x);
    float vortex = (1.0 - smoothstep(2.0, 13.0, target)) * sin(angle * 3.0 + t * 1.8);
    return 0.12 + head * 0.25 + vortex * 0.18;
  }
  if (effect == 5) {
    float hot = pow(max(0.0, 1.0 - abs(field.y - cycle)), 20.0);
    float spark = step(0.992, fract(sin(dot(floor(page * 0.4 + t), vec2(12.9898, 78.233))) * 43758.5453));
    return 0.12 + hot * 0.66 + spark * seal * 0.35;
  }
  return 0.14 + head * 0.22 + seal * 0.10;
}
void main() {
  vec2 page = vec2(gl_FragCoord.x, uResolution.y * uDpr - gl_FragCoord.y) / uDpr;
  vec2 p = page - uRect.xy;
  vec2 uv = p / max(uRect.zw, vec2(1.0));
  float mask = frameMask(p), flow = uv.x;
  vec2 field = vec2(0.0);
  if (uKind == 1) mask *= 0.55;
  else if (uKind == 2) mask = (1.0 - smoothstep(0.0, 2.0, abs(p.y - uRect.w + 1.0))) * 0.35;
  else if (uKind == 3) mask = (1.0 - smoothstep(0.0, 2.0, abs(p.y - uRect.w))) * step(p.x, min(64.0, uRect.z)) * 0.45;
  else if (uKind == 4) {
    field = connectorField(page);
    mask = 1.0 - smoothstep(1.0, 3.0, field.x);
    flow = field.y;
  }
  if (uEffect == 5) {
    outColor = uKind == 4 ? kovanyeConnector(field, page, mask) : kovanyeMaterial(p, uv, mask, flow);
    return;
  }
  float material = humanMaterial(uv, uTime, uPhase);
  if (uEffect == 1) material = reglaneMaterial(uv, uTime, uPhase);
  else if (uEffect == 2) material = ksiMaterial(uv, uTime, uPhase);
  else if (uEffect == 3) material = mornMaterial(uv, uTime, uPhase);
  else if (uEffect == 4) material = tikhieMaterial(uv, uTime, uPhase);
  else if (uEffect == 6) material = classicMaterial(uv, uTime, uPhase);
  if (uKind == 4) material = racialConnector(uEffect, field, page, uTime, uPhase);
  float event = uEventAge < 1.6 ? exp(-max(uEventAge, 0.0) * 5.0) : 0.0;
  float head = pow(max(0.0, 1.0 - abs(fract(flow - uTime * 0.7 + uPhase) - 0.5) * 2.0), 14.0);
  float state = 1.0 + (uState.x + uState.y) * 0.12;
  float alpha = mask * (material + head * 0.18 + event * 0.45) * uIntensity * state;
  outColor = vec4(uAccent, clamp(alpha, 0.0, uIntensity * 1.5));
}`

  return { VERTEX_SOURCE, FRAGMENT_SOURCE }
})
