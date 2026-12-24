// Preview render of the Scorpione RS for visual iteration (not shipped).
import bpy from 'bpy';
import { clearAll, setupStudio, aimCamera, removeObject } from 'lib.js';
import { DIM, LIVERIES, ensureCarMaterials, setLivery } from 'design.js';
import { buildParts } from 'body.js';
import { buildWheel } from 'wheel.js';

export async function runPreview(args = {}) {
  const outDir = args.out || 'C:/Users/User/AppData/Local/Temp/opencode/baku/scorpione_preview';
  const livery = LIVERIES.find((l) => l.id === (args.livery || LIVERIES[0].id)) || LIVERIES[0];
  const damaged = !!args.damaged;
  const shot = args.shot || 'all';

  clearAll();
  ensureCarMaterials();
  setLivery(livery, damaged);
  setupStudio({ width: 1100, height: 700 });

  const parts = buildParts(damaged);
  const hidden = new Set(args.hide || []);
  for (const [name, ob] of Object.entries(parts)) {
    if (hidden.has(name)) {
      ob.hide_render = true;
      ob.hide_viewport = true;
    }
  }
  const wheel = buildWheel();
  // buildWheel links its source object at the origin; hide it so only the four
  // instanced wheels below are rendered.
  wheel.hide_render = true;
  wheel.hide_viewport = true;
  const wheelSpots = [
    [-DIM.wheelX, DIM.frontAxleY, DIM.wheelRadius],
    [DIM.wheelX, DIM.frontAxleY, DIM.wheelRadius],
    [-DIM.wheelX, DIM.rearAxleY, DIM.wheelRadius],
    [DIM.wheelX, DIM.rearAxleY, DIM.wheelRadius],
  ];
  for (let i = 0; i < wheelSpots.length; i++) {
    const ob = bpy.data.objects.new('preview_wheel_' + i, wheel.data);
    bpy.context.scene.collection.objects.link(ob);
    ob.location = wheelSpots[i];
  }

  const partStats = {};
  let carVerts = 0, carTris = 0;
  for (const [name, ob] of Object.entries(parts)) {
    let tris = 0;
    for (const p of ob.data.polygons) tris += Math.max(0, p.loop_total - 2);
    partStats[name] = { verts: ob.data.vertices.length, tris };
    carVerts += ob.data.vertices.length;
    carTris += tris;
  }
  let wheelTris = 0;
  for (const p of wheel.data.polygons) wheelTris += Math.max(0, p.loop_total - 2);
  const stats = {
    body: { verts: carVerts, tris: carTris },
    wheel: { verts: wheel.data.vertices.length, tris: wheelTris },
    sceneFourWheels: { tris: carTris + 4 * wheelTris },
    parts: partStats,
  };

  const views = {
    front34: { pos: [5.4, 5.8, 2.15], target: [0, 0.15, 0.55], lens: 56 },
    rear34: { pos: [-5.4, -5.7, 2.15], target: [0, -0.1, 0.58], lens: 56 },
    side: { pos: [9.2, 0.0, 1.05], target: [0, 0, 0.55], lens: 62 },
    top34: { pos: [4.6, 4.4, 4.2], target: [0, 0.05, 0.45], lens: 56 },
    low: { pos: [4.8, 5.0, 0.95], target: [0, 0.15, 0.5], lens: 56 },
    front: { pos: [0.0, 7.8, 0.9], target: [0, 0, 0.55], lens: 62 },
    rear: { pos: [0.0, -7.8, 0.95], target: [0, 0, 0.6], lens: 62 },
    rear_close: { pos: [-3.0, -3.0, 1.55], target: [-0.5, -0.45, 0.85], lens: 60 },
    wheel_close: { pos: [2.45, 1.85, 0.62], target: [0.85, 1.20, 0.38], lens: 62 },
    bay: { pos: [2.6, 3.9, 2.05], target: [0, 1.3, 0.60], lens: 52 },
    engine_bay: { pos: [2.5, -3.9, 1.95], target: [0, -1.55, 0.68], lens: 52 },
    underside: { pos: [3.6, 2.6, -1.15], target: [0, 0.0, 0.35], lens: 46, noGround: true },
    cabin: { pos: [1.6, 2.6, 2.7], target: [0, -0.05, 0.75], lens: 48 },
    rocker: { pos: [3.6, 0.9, 0.62], target: [0.80, 0.15, 0.33], lens: 55 },
  };

  const rendered = [];
  const names = shot === 'all'
    ? Object.keys(views).filter((n) => !n.startsWith('bay') && n !== 'engine_bay' && n !== 'underside' && n !== 'cabin' && n !== 'rocker')
    : [shot];
  for (const name of names) {
    const v = views[name];
    if (!v) continue;
    const under = !!(v.noGround || args.noGround);
    const ground = bpy.data.objects.get('StudioGround');
    if (ground !== null) ground.hide_render = under;
    if (under) {
      for (const [nm, energy, rot] of [
        ['PreviewUnderA', 2.6, [2.55, 0, 0.35]],
        ['PreviewUnderB', 1.5, [2.55, 0, Math.PI + 0.35]],
      ]) {
        removeObject(nm);
        const ld = bpy.data.lights.new(nm, 'SUN');
        ld.energy = energy;
        ld.angle = 0.10;
        const lo = bpy.data.objects.new(nm, ld);
        bpy.context.scene.collection.objects.link(lo);
        lo.rotation_euler = rot;
      }
    }
    aimCamera(v.pos, v.target, v.lens);
    const path = `${outDir}/${livery.id}${damaged ? '_damaged' : ''}_${name}.png`;
    const res = await ba.render.frame({ path, preset: 'scene', attach: 'none' });
    if (under) { removeObject('PreviewUnderA'); removeObject('PreviewUnderB'); }
    rendered.push({ name, path, bytes: res.bytes });
  }

  return { stats, rendered, damage: damaged, livery: livery.id };
}
