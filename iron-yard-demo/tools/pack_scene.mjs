import fs from 'node:fs';
import zlib from 'node:zlib';
const [, , input, output] = process.argv;
if (!input || !output) { console.error('usage: pack_scene.mjs <iron_yard_scene.ndjson> <scene.bin>'); process.exit(2); }
const lines = fs.readFileSync(input, 'utf8').split(/\r?\n/).filter(Boolean);
const header = JSON.parse(lines[0]);
const objs = [];
for (let i = 1; i < lines.length; i++) {
  const o = JSON.parse(lines[i]);
  if (o.chunk) for (const r of o.chunk) objs.push(r);
}
if (objs.length !== header.total) throw new Error(`expected ${header.total} objects, got ${objs.length}`);
const geos = [];
const geoKey = new Map();
const objRecords = [];
for (const o of objs) {
  let gi = -1;
  if (o.geo && o.geo.v) {
    const v = o.geo.v, n = o.geo.n, idx = o.geo.idx;
    if (v.length % 3) throw new Error(`v not multiple of 3: ${o.name}`);
    const verts = v.length / 3;
    if (!n || n.length !== v.length) throw new Error(`normals mismatch: ${o.name}`);
    if (!idx || idx.length % 3) throw new Error(`indices mismatch: ${o.name}`);
    // Key: vertex + normal + index data. Shared meshes reuse arrays.
    const key = `${verts}:${idx.length}:${v[0] ?? 0},${v[1] ?? 0},${v[2] ?? 0}:${v[v.length - 1] ?? 0}:${o.name.split(' ')[0]}`;
    let hit = geoKey.get(key);
    if (hit === undefined) {
      // Stronger key to avoid accidental collision: full vertex and index hash (cheap djb2 over floats bytes)
      const hash = (arr) => { let h = 5381; for (let i = 0; i < arr.length; i += Math.max(1, (arr.length / 600) | 0)) { const q = Math.round(arr[i] * 1000); h = ((h * 33) ^ (q & 0xffff)) >>> 0; } return h; };
      const fullKey = `${verts}:${idx.length}:${hash(v)}:${hash(idx)}:${hash(n)}`;
      hit = geoKey.get(fullKey);
      if (hit === undefined) {
        gi = geos.length;
        geos.push({ v: Float32Array.from(v), n: Float32Array.from(n), idx: Uint32Array.from(idx) });
        geoKey.set(fullKey, gi);
      } else gi = hit;
    } else gi = hit;
  }
  const type = o.type === 'Mesh' ? 1 : o.type === 'PerspectiveCamera' || o.type === 'OrthographicCamera' ? 2 : o.type === 'DirectionalLight' ? 3 : 0;
  objRecords.push({ name: o.name, type, visible: o.visible !== false, gi, p: o.position || { x: 0, y: 0, z: 0 }, r: o.rotation || { x: 0, y: 0, z: 0 }, s: o.scale || { x: 1, y: 1, z: 1 } });
}
let totalBytes = 16;
for (const g of geos) totalBytes += 8 + g.v.byteLength * 2 + g.idx.byteLength;
for (const r of objRecords) totalBytes += 2 + Buffer.byteLength(r.name) + 2 + 4 + 36;
const buf = Buffer.allocUnsafe(totalBytes);
let off = 0;
buf.write('IYS1', off, 'ascii'); off += 4;
buf.writeUInt32LE(geos.length, off); off += 4;
buf.writeUInt32LE(objRecords.length, off); off += 4;
buf.writeUInt32LE(0, off); off += 4;
for (const g of geos) {
  const verts = g.v.length / 3;
  buf.writeUInt32LE(verts, off); off += 4;
  buf.writeUInt32LE(g.idx.length, off); off += 4;
  for (const a of [g.v, g.n, g.idx]) {
    Buffer.from(a.buffer, a.byteOffset, a.byteLength).copy(buf, off);
    off += a.byteLength;
  }
}
for (const r of objRecords) {
  const nameBuf = Buffer.from(r.name, 'utf8');
  buf.writeUInt16LE(nameBuf.length, off); off += 2;
  nameBuf.copy(buf, off); off += nameBuf.length;
  buf.writeUInt8(r.type, off); off += 1;
  buf.writeUInt8(r.visible ? 1 : 0, off); off += 1;
  buf.writeInt32LE(r.gi, off); off += 4;
  for (const v of [r.p.x, r.p.y, r.p.z, r.r.x, r.r.y, r.r.z, r.s.x, r.s.y, r.s.z]) {
    buf.writeFloatLE(v, off); off += 4;
  }
}
if (off !== totalBytes) throw new Error(`size mismatch ${off} != ${totalBytes}`);
const gz = zlib.gzipSync(buf, { level: 9 });
fs.writeFileSync(output, gz);
console.log(JSON.stringify({ objects: objRecords.length, geometries: geos.length, bytes: buf.length, gzipBytes: gz.length, verts: geos.reduce((s, g) => s + g.v.length / 3, 0), tris: geos.reduce((s, g) => s + g.idx.length / 3, 0) }));

