// Shared body surfaces, greenhouse layout, damage and sweep helpers for the Vandal Coupe.
import {
  V, clamp, lerp, smoothstep, MeshBuilder, loftRingsGeo, sweepProfileGeo, gridSurfaceGeo,
  roundedRectProfile, orientClosedByVolume, beamGeo,
} from 'lib.js';
import { DIM, halfWidth, halfSection, topSurfaceZ, sidePoint } from 'design.js';

export const Z_BASE = 0.342;

// ---------------------------------------------------------------- damage ----
export function pushVerts(mb, center, radius, depth, dir, power = 2.0) {
  const n = V.norm(dir);
  for (const p of mb.verts) {
    const dx = p[0] - center[0], dy = p[1] - center[1], dz = p[2] - center[2];
    const dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
    if (dist >= radius) continue;
    const f = Math.pow(1 - dist / radius, power);
    p[0] += n[0] * depth * f;
    p[1] += n[1] * depth * f;
    p[2] += n[2] * depth * f;
  }
}

export function dentList(mb, list) {
  for (const d of list) {
    pushVerts(mb, d[0], d[1], d[2], d[3], d[4] === undefined ? 2.0 : d[4]);
  }
}

// ------------------------------------------------------------ body curve ----
export function outerSideX(y, z) {
  const { pts } = halfSection(y);
  if (z <= pts[1][1]) return pts[1][0];
  for (let i = 1; i < 13; i++) {
    const a = pts[i], b = pts[i + 1];
    if (z <= b[1] + 1e-9) {
      const t = clamp((z - a[1]) / Math.max(b[1] - a[1], 1e-6), 0, 1);
      return lerp(a[0], b[0], t);
    }
  }
  return pts[13][0];
}

// Dense stations for the lofted shell (smooth arches and rounded nose/tail).
function makeShellY() {
  const raw = [];
  for (let y = -2.32; y <= 2.3201; y += 0.08) raw.push(y);
  for (const y of [-2.32, -2.305, -2.28, -2.24, -2.18, -2.11, 2.11, 2.17, 2.22, 2.26, 2.29, 2.31, 2.32]) raw.push(y);
  for (const yc of [DIM.frontAxleY, DIM.rearAxleY]) {
    for (let k = -8; k <= 8; k++) raw.push(yc + k * 0.05);
  }
  raw.sort((a, b) => a - b);
  const out = [];
  for (const y of raw) {
    const v = clamp(y, -2.32, 2.32);
    if (out.length === 0 || v - out[out.length - 1] > 0.012) out.push(Math.round(v * 1000) / 1000);
  }
  if (out[0] > -2.32) out.unshift(-2.32);
  if (out[out.length - 1] < 2.32) out.push(2.32);
  return out;
}
export const SHELL_Y = makeShellY();

export function stationSpan(y) {
  const ys = SHELL_Y;
  const yy = clamp(y, ys[0], ys[ys.length - 1]);
  let lo = 0, hi = ys.length - 1;
  while (hi - lo > 1) {
    const mid = (lo + hi) >> 1;
    if (ys[mid] <= yy) lo = mid; else hi = mid;
  }
  const y0 = ys[lo], y1 = ys[hi];
  return { y0, y1, t: clamp((yy - y0) / Math.max(y1 - y0, 1e-6), 0, 1) };
}

export function shellSideX(y, z) {
  const s = stationSpan(y);
  return lerp(outerSideX(s.y0, z), outerSideX(s.y1, z), s.t);
}

export function loftSidePoint(side, y, v) {
  const s = stationSpan(clamp(y, SHELL_Y[0], SHELL_Y[SHELL_Y.length - 1]));
  const a = sidePoint(side, s.y0, v), b = sidePoint(side, s.y1, v);
  return [lerp(a[0], b[0], s.t), y, lerp(a[2], b[2], s.t)];
}

// Point offset along the outward normal of the body side at (y, v).
export function sideOffsetPoint(side, y, v, off) {
  const vv = clamp(v, 0, 1);
  const p = sidePoint(1, y, vv);
  const a = sidePoint(1, y, Math.max(0, vv - 0.025));
  const b = sidePoint(1, y, Math.min(1, vv + 0.025));
  let nx = b[2] - a[2], nz = -(b[0] - a[0]);
  const l = Math.hypot(nx, nz) || 1;
  nx /= l; nz /= l;
  return [side * (p[0] + nx * off), y, p[2] + nz * off];
}

// Invert the side curve: v parameter (0 rocker .. 1 shoulder) at a given height.
export function sideVAtZ(y, z) {
  const { pts } = halfSection(y);
  if (z <= pts[3][1]) return 0;
  for (let i = 3; i < 11; i++) {
    const a = pts[i], b = pts[i + 1];
    if (z <= b[1] + 1e-6) {
      const t = clamp((z - a[1]) / Math.max(b[1] - a[1], 1e-6), 0, 1);
      return ((i - 3) + t) / 8;
    }
  }
  return 1;
}

export function sideSuffix(side) { return side < 0 ? 'l' : 'r'; }

// ------------------------------------------------------------------ roof ----
export const ROOF_X = 0.648, ROOF_Y0 = -0.545, ROOF_Y1 = 0.245, RAIL_X = 0.618;
export const RAIL_HW = 0.028, RAIL_HZ = 0.026;
export function roofSurface(x, y) {
  const qx = Math.min(1, Math.abs(x) / ROOF_X);
  const q = clamp((y - ROOF_Y0) / (ROOF_Y1 - ROOF_Y0), 0, 1);
  const crown = 0.046 * (0.5 + 0.5 * Math.cos(Math.PI * qx));
  const camber = 0.026 * Math.sin(Math.PI * q);
  const dropFront = 0.023 * smoothstep(0.66, 1.0, q);
  const dropRear = 0.012 * (1 - smoothstep(0.0, 0.34, q));
  return 1.288 + crown + camber - dropFront - dropRear;
}
export function railBottomZ(y) { return roofSurface(RAIL_X, y) - 0.049; }
export function railCenterZ(y) { return roofSurface(RAIL_X, y) - 0.023; }

// ---------------------------------------------------- windshield / rear ------
export const WS_Y0 = 0.806, WS_Y1 = 0.232, WS_XB = 0.800, WS_XT = 0.622;
export const WS_N = V.norm([0, 0.562, 0.827]);
export function wsBottomZ(x) { return topSurfaceZ(WS_Y0, Math.min(Math.abs(x), 0.80)) + 0.010; }
export function wsTopZ(x) { return roofSurface(Math.min(Math.abs(x), ROOF_X), 0.238) - 0.010; }
export function wsPoint(u, v) {
  const t = clamp(v, 0, 1), uu = clamp(u, 0, 1);
  const halfW = lerp(WS_XB, WS_XT, t);
  const x = (2 * uu - 1) * halfW;
  const bow = 0.014 * Math.sin(Math.PI * uu) * Math.sin(Math.PI * t);
  const y = lerp(WS_Y0, WS_Y1, t) + WS_N[1] * bow;
  const z = lerp(wsBottomZ(x), wsTopZ(x), t) + WS_N[2] * bow;
  return [x, y, z];
}
export function wsSurfaceAt(x, y) {
  const v = clamp((WS_Y0 - y) / (WS_Y0 - WS_Y1), 0, 1);
  const halfW = lerp(WS_XB, WS_XT, v);
  const u = clamp(0.5 + x / (2 * halfW), 0, 1);
  return wsPoint(u, v);
}

export const RG_Y0 = -1.195, RG_Y1 = -0.535, RG_XB = 0.620, RG_XT = 0.588;
export const RG_N = V.norm([0, -0.520, 0.854]);
export function rgBottomZ(x) { return topSurfaceZ(RG_Y0, Math.min(Math.abs(x), 0.70)) + 0.010; }
export function rgTopZ(x) { return roofSurface(Math.min(Math.abs(x), ROOF_X), -0.541) - 0.010; }
export function rgPoint(u, v) {
  const t = clamp(v, 0, 1), uu = clamp(u, 0, 1);
  const halfW = lerp(RG_XB, RG_XT, t);
  const x = (2 * uu - 1) * halfW;
  const bow = 0.013 * Math.sin(Math.PI * uu) * Math.sin(Math.PI * t);
  const y = lerp(RG_Y0, RG_Y1, t) + RG_N[1] * bow;
  const z = lerp(rgBottomZ(x), rgTopZ(x), t) + RG_N[2] * bow;
  return [x, y, z];
}

// ------------------------------------------------------------ side glass ----
export const SILL_Z = 0.850;
export function sideGlassPoint(side, kind, u, v) {
  const uu = clamp(u, 0, 1), vv = clamp(v, 0, 1);
  let yb, yt;
  if (kind === 'door') {
    yb = lerp(0.796, -0.090, uu);
    yt = lerp(0.204, -0.158, uu);
  } else {
    yb = lerp(-0.088, -1.075, uu);
    yt = lerp(-0.158, -0.520, uu);
  }
  const y = lerp(yb, yt, vv);
  const topZ = railBottomZ(clamp(y, ROOF_Y0 + 0.012, ROOF_Y1 - 0.012)) + 0.012;
  const z = lerp(SILL_Z, topZ, vv);
  const xb = loftSidePoint(1, clamp(y, -1.15, 0.86), 0.978)[0];
  const bow = 0.011 * Math.sin(Math.PI * uu) * Math.sin(Math.PI * vv);
  const x = lerp(xb, 0.602, vv) + bow;
  return [side * x, y, z];
}

// Height of the shell top including the rounded shoulder down to p10.
export function shoulderTopZ(y, x) {
  const { pts } = halfSection(y);
  const ax = Math.abs(x);
  const p10 = pts[10], p11 = pts[11], p12 = pts[12], p13 = pts[13];
  if (ax >= p10[0]) return p10[1];
  if (ax >= p11[0]) {
    const t = (ax - p11[0]) / Math.max(p10[0] - p11[0], 1e-6);
    return lerp(p11[1], p10[1], t);
  }
  if (ax >= p12[0]) {
    const t = (ax - p12[0]) / Math.max(p11[0] - p12[0], 1e-6);
    return lerp(p12[1], p11[1], t);
  }
  return topSurfaceZ(y, x);
}

// --------------------------------------------------------------- sweeps -----
export function pathSweep(pathXY, zCenter, profileUV) {
  const frames = [];
  for (let i = 0; i < pathXY.length; i++) {
    const p0 = pathXY[Math.max(0, i - 1)];
    const p1 = pathXY[Math.min(pathXY.length - 1, i + 1)];
    let tx = p1[0] - p0[0], ty = p1[1] - p0[1];
    const l = Math.hypot(tx, ty) || 1;
    tx /= l; ty /= l;
    frames.push({ o: [pathXY[i][0], pathXY[i][1], zCenter], u: [-ty, tx, 0], v: [0, 0, 1] });
  }
  return sweepProfileGeo(profileUV, frames, false);
}

export function quadPath(p0, p1, p2, n) {
  const out = [];
  for (let i = 0; i <= n; i++) {
    const t = i / n, a = (1 - t) * (1 - t), b = 2 * t * (1 - t), c = t * t;
    out.push([
      a * p0[0] + b * p1[0] + c * p2[0],
      a * p0[1] + b * p1[1] + c * p2[1],
      a * p0[2] + b * p1[2] + c * p2[2],
    ]);
  }
  return out;
}

export function curvedBeamGeo(points, width, height, chamfer) {
  const frames = [];
  for (let i = 0; i < points.length; i++) {
    const a = points[Math.max(0, i - 1)], b = points[Math.min(points.length - 1, i + 1)];
    const t = V.norm(V.sub(b, a));
    let u = V.cross(t, [0, 0, 1]);
    if (V.len(u) < 1e-4) u = [1, 0, 0];
    u = V.norm(u);
    const v = V.norm(V.cross(u, t));
    frames.push({ o: points[i], u, v });
  }
  return sweepProfileGeo(roundedRectProfile(-width / 2, width / 2, -height / 2, height / 2, chamfer), frames, false);
}

// Lofted rectangular beam with a varying half-width (for the fastback C buttress).
export function varyingBeamGeo(points, halfWidths, height, chamfer) {
  const rings = [];
  for (let i = 0; i < points.length; i++) {
    const a = points[Math.max(0, i - 1)], b = points[Math.min(points.length - 1, i + 1)];
    const t = V.norm(V.sub(b, a));
    const u = [1, 0, 0];
    let v = V.cross(u, t);
    if (V.len(v) < 1e-4) v = [0, 0, 1];
    v = V.norm(v);
    const hw = halfWidths[i];
    const prof = roundedRectProfile(-hw, hw, -height / 2, height / 2, chamfer);
    const ring = prof.map(([pu, pv]) => V.add(points[i], V.add(V.mul(u, pu), V.mul(v, pv))));
    rings.push(ring);
  }
  return loftRingsGeo(rings, true, true);
}

export function headerGeo(y, halfY, halfZ, zFn, chamfer = 0.012, n = 14, xHalf = 0.622) {
  const frames = [];
  for (let i = 0; i <= n; i++) {
    const x = -xHalf + 2 * xHalf * (i / n);
    frames.push({ o: [x, y, zFn(x)], u: [0, 1, 0], v: [0, 0, 1] });
  }
  return sweepProfileGeo(roundedRectProfile(-halfY, halfY, -halfZ, halfZ, chamfer), frames, false);
}

export function pathYAtX(path, x) {
  for (let i = 0; i < path.length - 1; i++) {
    const a = path[i], b = path[i + 1];
    if ((a[0] <= x && x <= b[0]) || (b[0] <= x && x <= a[0])) {
      const t = (x - a[0]) / Math.max(Math.abs(b[0] - a[0]), 1e-6) * (b[0] >= a[0] ? 1 : -1);
      return lerp(a[1], b[1], clamp(t, 0, 1));
    }
  }
  return path[path.length - 1][1];
}

// ---------------------------------------------------------- glass grids -----
export function glassGrid(nu, nv, fn, skipFn = null) {
  const verts = [], faces = [], faceSmooth = [];
  const idx = [];
  for (let iv = 0; iv <= nv; iv++) {
    const row = [];
    for (let iu = 0; iu <= nu; iu++) {
      row.push(verts.length);
      verts.push(fn(iu / nu, iv / nv));
    }
    idx.push(row);
  }
  for (let iv = 0; iv < nv; iv++) {
    for (let iu = 0; iu < nu; iu++) {
      const uc = (iu + 0.5) / nu, vc = (iv + 0.5) / nv;
      if (skipFn && skipFn(uc, vc, iu, iv)) continue;
      const a = idx[iv][iu], b = idx[iv][iu + 1], c = idx[iv + 1][iu + 1], d = idx[iv + 1][iu];
      faces.push([a, b, c, d]);
      faceSmooth.push(true);
    }
  }
  return { verts, faces, faceSmooth };
}

// Thin bright spider-crack lines mapped onto a glass surface fn(u, v).
export function addCracks(mb, mapUV, cu, cv, rays, offVec, mat = 'chrome') {
  for (const [ang, len, segs, jitter] of rays) {
    const pts = [V.add(mapUV(cu, cv), offVec)];
    let a = ang;
    for (let k = 1; k <= segs; k++) {
      const t = k / segs;
      const wob = (k % 2 === 0 ? 1 : -1) * jitter * t;
      a += wob;
      let u = cu + Math.cos(a) * len * t * 0.86;
      let v = cv + Math.sin(a) * len * t * 0.86;
      if (Math.abs(u - 0.5) > 0.5 || v < 0 || v > 1) break;
      pts.push(V.add(mapUV(clamp(u, 0, 1), clamp(v, 0, 1)), offVec));
    }
    for (let k = 0; k < pts.length - 1; k++) {
      const p0 = pts[k], p1 = pts[k + 1];
      if (V.len(V.sub(p1, p0)) < 1e-4) continue;
      mb.addGeo(beamGeo(p0, p1, 0.0055, 0.0035, 0.0012), mat);
    }
  }
}
