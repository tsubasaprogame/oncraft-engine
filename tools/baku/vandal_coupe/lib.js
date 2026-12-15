// Geometry, material and studio helpers for Baku (Psychoscript) car authoring.
import bpy from 'bpy';
import { Vector } from 'mathutils';

// ---------------------------------------------------------------- math ------
export const V = {
  add: (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]],
  sub: (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]],
  mul: (a, s) => [a[0] * s, a[1] * s, a[2] * s],
  dot: (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2],
  cross: (a, b) => [
    a[1] * b[2] - a[2] * b[1],
    a[2] * b[0] - a[0] * b[2],
    a[0] * b[1] - a[1] * b[0],
  ],
  len: (a) => Math.hypot(a[0], a[1], a[2]),
  norm: (a) => {
    const l = Math.hypot(a[0], a[1], a[2]) || 1;
    return [a[0] / l, a[1] / l, a[2] / l];
  },
  lerp: (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t],
};

export const clamp = (x, a, b) => Math.max(a, Math.min(b, x));
export const smoothstep = (a, b, x) => {
  const t = clamp((x - a) / (b - a), 0, 1);
  return t * t * (3 - 2 * t);
};
export const lerp = (a, b, t) => a + (b - a) * t;

// Piecewise smooth curve through [[y, value], ...] sorted by y ascending.
export function curveValue(keys, y) {
  if (y <= keys[0][0]) return keys[0][1];
  const last = keys[keys.length - 1];
  if (y >= last[0]) return last[1];
  for (let i = 0; i < keys.length - 1; i++) {
    const a = keys[i], b = keys[i + 1];
    if (y <= b[0]) {
      const t = (y - a[0]) / (b[0] - a[0]);
      return lerp(a[1], b[1], t * t * (3 - 2 * t));
    }
  }
  return last[1];
}

// ------------------------------------------------------------ materials -----
export function hexToLinear(hex) {
  const v = hex.replace('#', '');
  const ch = [0, 2, 4].map((i) => parseInt(v.slice(i, i + 2), 16) / 255);
  return ch.map((c) => (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4)));
}

export function ensureMat(name, hex, metallic = 0.0, roughness = 0.5, emission = null, emissionStrength = 0.0) {
  let mat = bpy.data.materials.get(name);
  if (mat === null) mat = bpy.data.materials.new(name);
  mat.use_nodes = true;
  const nodes = Array.from(mat.node_tree.nodes);
  const bsdf = nodes.find((n) => n.type === 'BSDF_PRINCIPLED');
  if (!bsdf) throw new Error('material ' + name + ' has no Principled BSDF');
  bsdf.inputs.get('Base Color').default_value = [...hexToLinear(hex), 1.0];
  bsdf.inputs.get('Metallic').default_value = metallic;
  bsdf.inputs.get('Roughness').default_value = roughness;
  if (emission !== null) {
    const ec = bsdf.inputs.get('Emission Color');
    if (ec) ec.default_value = [...hexToLinear(emission), 1.0];
    const es = bsdf.inputs.get('Emission Strength');
    if (es) es.default_value = emissionStrength;
  }
  mat.diffuse_color = [...hexToLinear(hex), 1.0];
  return mat;
}

// -------------------------------------------------------- mesh builders -----
export class MeshBuilder {
  constructor() {
    this.verts = [];
    this.faces = [];
    this.mats = [];
    this.smooth = [];
  }

  addVerts(list) {
    const base = this.verts.length;
    for (const p of list) this.verts.push([p[0], p[1], p[2]]);
    return base;
  }

  addFace(indices, mat, smooth = true) {
    this.faces.push(indices);
    this.mats.push(mat);
    this.smooth.push(smooth);
    return this.faces.length - 1;
  }

  addGeo(geo, material = null, smooth = true) {
    const base = this.verts.length;
    for (const p of geo.verts) this.verts.push([p[0], p[1], p[2]]);
    const fm = geo.faceMats || null;
    for (let f = 0; f < geo.faces.length; f++) {
      this.faces.push(geo.faces[f].map((i) => base + i));
      this.mats.push(fm && fm[f] ? fm[f] : (material || geo.material || 'default'));
      const sm = geo.faceSmooth ? geo.faceSmooth[f] : (geo.smooth !== undefined ? geo.smooth : smooth);
      this.smooth.push(sm);
    }
    return this;
  }

  get triangleCount() {
    let n = 0;
    for (const f of this.faces) n += Math.max(0, f.length - 2);
    return n;
  }
}

export function orientClosedByVolume(geo) {
  let vol = 0;
  for (const f of geo.faces) {
    for (let i = 1; i < f.length - 1; i++) {
      const a = geo.verts[f[0]], b = geo.verts[f[i]], c = geo.verts[f[i + 1]];
      vol += (a[0] * (b[1] * c[2] - b[2] * c[1]) -
              a[1] * (b[0] * c[2] - b[2] * c[0]) +
              a[2] * (b[0] * c[1] - b[1] * c[0])) / 6.0;
    }
  }
  if (vol < 0) {
    geo.faces = geo.faces.map((f) => [...f].reverse());
    if (geo.faceSmooth) geo.faceSmooth = [...geo.faceSmooth];
    if (geo.faceMats) geo.faceMats = [...geo.faceMats];
  }
  return geo;
}

export function transformVerts(verts, mat4) {
  if (!mat4) return verts;
  const r = mat4.r, t = mat4.t;
  return verts.map((p) => [
    r[0][0] * p[0] + r[0][1] * p[1] + r[0][2] * p[2] + t[0],
    r[1][0] * p[0] + r[1][1] * p[1] + r[1][2] * p[2] + t[1],
    r[2][0] * p[0] + r[2][1] * p[1] + r[2][2] * p[2] + t[2],
  ]);
}

export function eulerMat(rx, ry, rz, t = [0, 0, 0]) {
  const cx = Math.cos(rx), sx = Math.sin(rx);
  const cy = Math.cos(ry), sy = Math.sin(ry);
  const cz = Math.cos(rz), sz = Math.sin(rz);
  const r = [
    [cy * cz, sx * sy * cz - cx * sz, cx * sy * cz + sx * sz],
    [cy * sz, sx * sy * sz + cx * cz, cx * sy * sz - sx * cz],
    [-sy, sx * cy, cx * cy],
  ];
  return { r, t };
}

// Chamfered box: 24 verts, 6 faces + 12 edge quads + 8 corner tris = 44 tris.
export function chamferBoxGeo(center, size, bevel = 0.012, mat4 = null) {
  const [hx, hy, hz] = [size[0] / 2, size[1] / 2, size[2] / 2];
  const b = Math.min(bevel, hx * 0.45, hy * 0.45, hz * 0.45);
  const h = [hx, hy, hz];
  const verts = [];
  const index = {};
  for (const sx of [-1, 1]) for (const sy of [-1, 1]) for (const sz of [-1, 1]) {
    const s = [sx, sy, sz];
    for (let a = 0; a < 3; a++) {
      const p = [0, 0, 0];
      for (let k = 0; k < 3; k++) p[k] = s[k] * (k === a ? h[k] : h[k] - b);
      index[sx + ',' + sy + ',' + sz + ',' + a] = verts.length;
      verts.push(p);
    }
  }
  const key = (s, a) => index[s[0] + ',' + s[1] + ',' + s[2] + ',' + a];
  const faces = [];
  const faceSmooth = [];
  const push = (idx, smooth = false) => { faces.push(idx); faceSmooth.push(smooth); };
  for (let a = 0; a < 3; a++) {
    for (const sa of [-1, 1]) {
      const bAx = (a + 1) % 3, cAx = (a + 2) % 3;
      const loop = [];
      for (const [sb, sc] of [[-1, -1], [1, -1], [1, 1], [-1, 1]]) {
        const s = [0, 0, 0];
        s[a] = sa; s[bAx] = sb; s[cAx] = sc;
        loop.push(key(s, a));
      }
      push(loop, false);
    }
  }
  for (let a = 0; a < 3; a++) {
    const bAx = (a + 1) % 3, cAx = (a + 2) % 3;
    for (const sb of [-1, 1]) for (const sc of [-1, 1]) {
      const mk = (sa, type) => {
        const s = [0, 0, 0];
        s[a] = sa; s[bAx] = sb; s[cAx] = sc;
        return key(s, type);
      };
      const quad = [mk(-1, bAx), mk(1, bAx), mk(1, cAx), mk(-1, cAx)];
      push(quad, true);
    }
  }
  for (const sx of [-1, 1]) for (const sy of [-1, 1]) for (const sz of [-1, 1]) {
    const s = [sx, sy, sz];
    push([key(s, 0), key(s, 1), key(s, 2)], false);
  }
  let geo = { verts, faces, faceSmooth };
  geo = orientClosedByVolume(geo);
  let baseVerts = geo.verts;
  if (mat4) baseVerts = transformVerts(geo.verts, mat4);
  const outVerts = baseVerts.map((p) => [p[0] + center[0], p[1] + center[1], p[2] + center[2]]);
  return { verts: outVerts, faces: geo.faces, faceSmooth: geo.faceSmooth };
}

export function cylinderGeo(p0, p1, r0, r1, segments = 16, caps = true) {
  const axis = V.sub(p1, p0);
  const len = V.len(axis);
  const az = V.norm(axis);
  const ref = Math.abs(az[2]) < 0.9 ? [0, 0, 1] : [1, 0, 0];
  const u = V.norm(V.cross(az, ref));
  const v = V.cross(az, u);
  const verts = [];
  const ring0 = [], ring1 = [];
  for (let i = 0; i < segments; i++) {
    const ang = (i / segments) * Math.PI * 2;
    const d = V.add(V.mul(u, Math.cos(ang)), V.mul(v, Math.sin(ang)));
    ring0.push(verts.length); verts.push(V.add(p0, V.mul(d, r0)));
    ring1.push(verts.length); verts.push(V.add(p1, V.mul(d, r1)));
  }
  const faces = [];
  const faceSmooth = [];
  for (let i = 0; i < segments; i++) {
    const j = (i + 1) % segments;
    faces.push([ring0[i], ring0[j], ring1[j], ring1[i]]);
    faceSmooth.push(true);
  }
  if (caps) {
    faces.push([...ring0].reverse()); faceSmooth.push(false);
    faces.push([...ring1]); faceSmooth.push(false);
  }
  const geo = { verts, faces, faceSmooth };
  return orientClosedByVolume(geo);
}

// Revolve a closed [[x, r], ...] profile around the X axis (circle in Y-Z).
export function revolveXGeo(profile, segments = 36) {
  const n = profile.length;
  const verts = [];
  const rings = [];
  for (let s = 0; s < segments; s++) {
    const ang = (s / segments) * Math.PI * 2;
    const ca = Math.cos(ang), sa = Math.sin(ang);
    const ring = [];
    for (let k = 0; k < n; k++) {
      ring.push(verts.length);
      verts.push([profile[k][0], profile[k][1] * ca, profile[k][1] * sa]);
    }
    rings.push(ring);
  }
  const faces = [];
  for (let s = 0; s < segments; s++) {
    const a = rings[s], b = rings[(s + 1) % segments];
    for (let k = 0; k < n; k++) {
      const kn = (k + 1) % n;
      faces.push([a[k], a[kn], b[kn], b[k]]);
    }
  }
  const geo = { verts, faces };
  return orientClosedByVolume(geo);
}

// Sweep a closed 2D profile [[u, v], ...] along frames {o, u, v}.
export function sweepProfileGeo(profile, frames, closedPath = false) {
  const n = profile.length;
  const m = frames.length;
  const verts = [];
  const rings = [];
  for (let k = 0; k < m; k++) {
    const fr = frames[k];
    const ring = [];
    for (let j = 0; j < n; j++) {
      const [pu, pv] = profile[j];
      const p = V.add(fr.o, V.add(V.mul(fr.u, pu), V.mul(fr.v, pv)));
      ring.push(verts.length);
      verts.push(p);
    }
    rings.push(ring);
  }
  const faces = [];
  for (let k = 0; k < (closedPath ? m : m - 1); k++) {
    const a = rings[k], b = rings[(k + 1) % m];
    for (let j = 0; j < n; j++) {
      const jn = (j + 1) % n;
      faces.push([a[j], a[jn], b[jn], b[j]]);
    }
  }
  if (!closedPath) {
    faces.push([...rings[0]].reverse());
    faces.push([...rings[m - 1]]);
  }
  return orientClosedByVolume({ verts, faces });
}

export function loftRingsGeo(rings, capStart = true, capEnd = true, segmentMats = null) {
  const n = rings[0].length;
  const verts = [];
  const ringIdx = [];
  for (const ring of rings) {
    const idx = [];
    for (const p of ring) { idx.push(verts.length); verts.push(p); }
    ringIdx.push(idx);
  }
  const faces = [];
  const faceSmooth = [];
  const faceMats = [];
  const segFn = typeof segmentMats === 'function' ? segmentMats : null;
  const hasMats = !segFn && segmentMats !== null && segmentMats !== undefined;
  for (let i = 0; i < ringIdx.length - 1; i++) {
    const a = ringIdx[i], b = ringIdx[i + 1];
    for (let j = 0; j < n; j++) {
      const jn = (j + 1) % n;
      faces.push([a[j], b[j], b[jn], a[jn]]);
      faceSmooth.push(true);
      if (segFn) faceMats.push(segFn(i, j) || null);
      else faceMats.push(hasMats ? (segmentMats[j] || null) : null);
    }
  }
  if (capStart) {
    faces.push([...ringIdx[0]].reverse());
    faceSmooth.push(false);
    faceMats.push(null);
  }
  if (capEnd) {
    faces.push([...ringIdx[ringIdx.length - 1]]);
    faceSmooth.push(false);
    faceMats.push(null);
  }
  const geo = orientClosedByVolume({ verts, faces, faceSmooth, faceMats });
  return geo;
}

export function gridSurfaceGeo(nu, nv, fn, flip = false) {
  const verts = [];
  const idx = [];
  for (let iv = 0; iv <= nv; iv++) {
    const row = [];
    for (let iu = 0; iu <= nu; iu++) {
      row.push(verts.length);
      verts.push(fn(iu / nu, iv / nv));
    }
    idx.push(row);
  }
  const faces = [];
  for (let iv = 0; iv < nv; iv++) {
    for (let iu = 0; iu < nu; iu++) {
      const a = idx[iv][iu], b = idx[iv][iu + 1], c = idx[iv + 1][iu + 1], d = idx[iv + 1][iu];
      faces.push(flip ? [a, d, c, b] : [a, b, c, d]);
    }
  }
  return { verts, faces };
}

// Closed thick panel from a parametric surface fn(u,v) and an inward offset vector.
export function panelGeo(nu, nv, fn, offsetVec) {
  const front = gridSurfaceGeo(nu, nv, fn, false);
  const verts = [...front.verts];
  const backStart = verts.length;
  for (const p of front.verts) {
    verts.push([p[0] + offsetVec[0], p[1] + offsetVec[1], p[2] + offsetVec[2]]);
  }
  const faces = [];
  const faceSmooth = [];
  for (const f of front.faces) { faces.push([...f]); faceSmooth.push(true); }
  for (const f of front.faces) {
    faces.push([...f].reverse().map((i) => i + backStart));
    faceSmooth.push(true);
  }
  const idx = (iu, iv) => iv * (nu + 1) + iu;
  const edge = (list) => {
    for (let k = 0; k < list.length - 1; k++) {
      const a = list[k], b = list[k + 1];
      faces.push([a, b, b + backStart, a + backStart]);
      faceSmooth.push(false);
    }
  };
  const top = [], bottom = [], left = [], right = [];
  for (let iu = 0; iu <= nu; iu++) { top.push(idx(iu, 0)); bottom.push(idx(iu, nv)); }
  for (let iv = 0; iv <= nv; iv++) { left.push(idx(0, iv)); right.push(idx(nu, iv)); }
  edge(top); edge(bottom); edge(left); edge(right);
  return orientClosedByVolume({ verts, faces, faceSmooth });
}

// Flat-ish closed plate from 4 corner points with thickness centred on the quad.
export function plateGeo(quad, thickness) {
  const p0 = quad[0], p1 = quad[1], p2 = quad[2], p3 = quad[3];
  const n = V.norm(V.cross(V.sub(p1, p0), V.sub(p3, p0)));
  const off = V.mul(n, thickness / 2);
  const verts = [
    ...quad.map((p) => V.add(p, off)),
    ...quad.map((p) => V.sub(p, off)),
  ];
  const faces = [
    [0, 1, 2, 3], [7, 6, 5, 4],
    [0, 4, 5, 1], [1, 5, 6, 2], [2, 6, 7, 3], [3, 7, 4, 0],
  ];
  return orientClosedByVolume({ verts, faces, faceSmooth: [true, true, false, false, false, false] });
}

// Rounded rectangle profile in (u, v) for sweepProfileGeo / beamGeo.
export function roundedRectProfile(u0, u1, v0, v1, ch = 0.02) {
  const c = Math.min(ch, (u1 - u0) * 0.4, (v1 - v0) * 0.4);
  return [
    [u0 + c, v0], [u1 - c, v0], [u1, v0 + c], [u1, v1 - c],
    [u1 - c, v1], [u0 + c, v1], [u0, v1 - c], [u0, v0 + c],
  ];
}

// Box-like beam between two 3D points with given width/height and chamfered corners.
export function beamGeo(p1, p2, width, height, chamfer = 0.012, rollRef = null) {
  const d = V.norm(V.sub(p2, p1));
  let ref = rollRef || [0, 0, 1];
  if (Math.abs(V.dot(d, ref)) > 0.92) ref = [0, 1, 0];
  let side = V.norm(V.cross(d, ref));
  if (V.len(side) < 1e-6) side = [1, 0, 0];
  const up = V.norm(V.cross(side, d));
  const hw = width / 2, hh = height / 2;
  const profile = roundedRectProfile(-hw, hw, -hh, hh, chamfer);
  const frames = [
    { o: p1, u: side, v: up },
    { o: p2, u: side, v: up },
  ];
  return sweepProfileGeo(profile, frames, false);
}

// Stretch a mesh builder's vertices near a point along `direction` (dent damage).
export function dentMesh(mb, center, radius, depth, direction) {
  const dir = V.norm(direction);
  for (const p of mb.verts) {
    const dist = V.len(V.sub(p, center));
    if (dist >= radius) continue;
    const t = 1 - dist / radius;
    const falloff = t * t * (3 - 2 * t);
    p[0] += dir[0] * depth * falloff;
    p[1] += dir[1] * depth * falloff;
    p[2] += dir[2] * depth * falloff;
  }
}

// ------------------------------------------------------------ scene utils ---
export function removeObject(name) {
  const ob = bpy.data.objects.get(name);
  if (ob !== null) {
    const mesh = ob.data;
    bpy.data.objects.remove(ob, { do_unlink: true });
    if (mesh && mesh.users === 0) {
      try { bpy.data.meshes.remove(mesh); } catch (e) {}
    }
    return true;
  }
  return false;
}

export function clearAll() {
  for (const ob of Array.from(bpy.data.objects)) {
    bpy.data.objects.remove(ob, { do_unlink: true });
  }
  for (const m of Array.from(bpy.data.meshes)) {
    if (m.users === 0) bpy.data.meshes.remove(m);
  }
  return bpy.data.objects.length;
}

export function makeObject(name, mb, { materials = null, parent = null, origin = null, smooth = false } = {}) {
  const mesh = bpy.data.meshes.new(name);
  const off = origin ? [-origin[0], -origin[1], -origin[2]] : [0, 0, 0];
  const verts = mb.verts.map((p) => [p[0] + off[0], p[1] + off[1], p[2] + off[2]]);
  mesh.from_pydata(verts, [], mb.faces);
  const matNames = [];
  if (materials) {
    for (const m of materials) matNames.push(m);
  } else {
    for (const m of mb.mats) if (!matNames.includes(m)) matNames.push(m);
  }
  for (const m of matNames) {
    const mat = bpy.data.materials.get(m);
    if (mat === null) throw new Error('unknown material ' + m + ' for ' + name);
    mesh.materials.append(mat);
  }
  const slots = new Int32Array(mb.mats.length);
  for (let i = 0; i < mb.mats.length; i++) {
    const s = matNames.indexOf(mb.mats[i]);
    if (s < 0) throw new Error('material ' + mb.mats[i] + ' is not assigned to ' + name);
    slots[i] = s;
  }
  mesh.polygons.foreach_set('material_index', slots);
  const sm = new Uint8Array(mb.smooth.length);
  for (let i = 0; i < mb.smooth.length; i++) sm[i] = mb.smooth[i] ? 1 : 0;
  mesh.polygons.foreach_set('use_smooth', sm);
  mesh.update();
  const ob = bpy.data.objects.new(name, mesh);
  bpy.context.scene.collection.objects.link(ob);
  if (parent !== null) ob.parent = parent;
  if (origin !== null) ob.location = origin;
  return ob;
}

export function meshStats(name) {
  const ob = bpy.data.objects.get(name);
  if (ob === null) return null;
  const me = ob.data;
  let tris = 0;
  for (const p of me.polygons) tris += Math.max(0, p.loop_total - 2);
  return { name, verts: me.vertices.length, polys: me.polygons.length, tris, mats: me.materials.length };
}

export function totalSceneStats(prefix = '') {
  let verts = 0, tris = 0, objs = 0;
  for (const ob of Array.from(bpy.data.objects)) {
    if (ob.type !== 'MESH' || !ob.name.startsWith(prefix)) continue;
    let t = 0;
    for (const p of ob.data.polygons) t += Math.max(0, p.loop_total - 2);
    verts += ob.data.vertices.length; tris += t; objs++;
  }
  return { objs, verts, tris };
}

// --------------------------------------------------------------- studio -----
export function setupStudio({ width = 1280, height = 800 } = {}) {
  let world = bpy.data.worlds.get('StudioWorld');
  if (world === null) world = bpy.data.worlds.new('StudioWorld');
  world.use_nodes = true;
  const bg = Array.from(world.node_tree.nodes).find((n) => n.type === 'BACKGROUND');
  if (bg) {
    bg.inputs.get('Color').default_value = [0.035, 0.042, 0.055, 1.0];
    bg.inputs.get('Strength').default_value = 1.0;
  }
  bpy.context.scene.world = world;

  removeObject('StudioGround');
  const mb = new MeshBuilder();
  const g = gridSurfaceGeo(1, 1, (u, v) => [(u - 0.5) * 60, (v - 0.5) * 60, 0], false);
  mb.addGeo(g, 'studio_ground', true);
  makeObject('StudioGround', mb, { materials: ['studio_ground'] });

  removeObject('StudioCam');
  const camData = bpy.data.cameras.new('StudioCam');
  camData.lens = 55;
  const cam = bpy.data.objects.new('StudioCam', camData);
  bpy.context.scene.collection.objects.link(cam);
  cam.location = [5.2, 4.8, 2.1];
  const target = new Vector([0, 0.05, 0.58]);
  cam.rotation_euler = target.sub(new Vector(cam.location)).to_track_quat('-Z', 'Y').to_euler();
  bpy.context.scene.camera = cam;

  for (const [nm, energy, angle] of [
    ['StudioKey', 3.6, [0.72, 0.15, 0.55]],
    ['StudioRim', 2.0, [0.95, -0.1, -2.2]],
    ['StudioFill', 1.1, [1.05, 0.0, 2.4]],
  ]) {
    removeObject(nm);
    const ld = bpy.data.lights.new(nm, 'SUN');
    ld.energy = energy;
    ld.angle = 0.08;
    const lo = bpy.data.objects.new(nm, ld);
    bpy.context.scene.collection.objects.link(lo);
    lo.rotation_euler = [angle[0], angle[1], angle[2]];
  }
  bpy.context.scene.render.resolution_x = width;
  bpy.context.scene.render.resolution_y = height;
  bpy.context.scene.render.resolution_percentage = 100;
  try { bpy.context.scene.render.engine = 'BLENDER_EEVEE'; } catch (e) {}
  try { bpy.context.scene.eevee.taa_render_samples = 96; } catch (e) {}
  for (const look of ['AgX - Medium High Contrast', 'Medium High Contrast', 'None']) {
    try { bpy.context.scene.view_settings.look = look; break; } catch (e) {}
  }
  ensureMat('studio_ground', '#4A4D52', 0.0, 0.82);
  return cam;
}

export function aimCamera(pos, target, lens = 55) {
  const cam = bpy.data.objects.get('StudioCam');
  if (!cam) throw new Error('StudioCam missing');
  cam.data.lens = lens;
  cam.location = pos;
  cam.rotation_euler = new Vector(target).sub(new Vector(pos)).to_track_quat('-Z', 'Y').to_euler();
  bpy.context.view_layer.update();
  return cam;
}

export function smoothByAngle(objects, angleDeg = 38) {
  bpy.ops.object.select_all({ action: 'DESELECT' });
  for (const ob of objects) {
    ob.hide_set(false);
    ob.select_set(true);
  }
  bpy.context.view_layer.objects.active = objects[0];
  bpy.ops.object.shade_smooth_by_angle({ angle: Math.PI * angleDeg / 180 });
  bpy.ops.object.select_all({ action: 'DESELECT' });
  return objects.length;
}
