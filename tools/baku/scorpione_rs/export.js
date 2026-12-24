// Export Scorpione RS GLB assets (wheel + 4 liveries x clean/damaged), plus
// truck_manifest.json, scorpione_rs.race-car.json and body_mounts.json.
// Run through build_assets.js.
import { clearAll } from 'lib.js';
import {
  CAR_ID, LIVERIES, OUT_DIR, ensureCarMaterials, setLivery, buildManifest, buildSpec, PARTS,
} from 'design.js';
import { buildMountsDocument } from 'mounts.js';
import { buildParts } from 'body.js';
import { buildWheel } from 'wheel.js';

export async function runExport({ outDir = OUT_DIR } = {}) {
  const report = [];

  // Shared wheel model: axis along X, centre at origin.
  clearAll();
  ensureCarMaterials();
  const wheel = buildWheel({ name: 'wheel' });
  const wheelRes = await ba.asset.export({
    path: `${outDir}/wheel.glb`,
    format: 'GLB',
    objects: [wheel.name],
    export_animations: false,
  });
  report.push({ file: 'wheel.glb', bytes: wheelRes.bytes, objects: wheelRes.objects.length });

  let partNames = [];
  let partMismatch = [];
  for (const livery of LIVERIES) {
    for (const damaged of [false, true]) {
      clearAll();
      ensureCarMaterials();
      setLivery(livery, damaged);
      const parts = buildParts(damaged);
      const names = Object.values(parts).map((ob) => ob.name);
      if (!damaged) {
        partNames = names;
        const declared = PARTS.map((p) => p[0]);
        const missing = declared.filter((n) => !names.includes(n));
        const extra = names.filter((n) => !declared.includes(n));
        partMismatch = [...missing.map((n) => `missing:${n}`), ...extra.map((n) => `extra:${n}`)];
      }
      const file = damaged ? `body_${livery.id}_damaged.glb` : `body_${livery.id}.glb`;
      const res = await ba.asset.export({
        path: `${outDir}/${file}`,
        format: 'GLB',
        objects: names,
        export_animations: false,
      });
      report.push({ file, bytes: res.bytes, objects: res.objects.length });
    }
  }

  fs.write(`${outDir}/truck_manifest.json`, JSON.stringify(buildManifest(), null, 2) + '\n');
  fs.write(`${outDir}/${CAR_ID}.race-car.json`, JSON.stringify(buildSpec(), null, 2) + '\n');
  fs.write(`${outDir}/body_mounts.json`, JSON.stringify(buildMountsDocument(), null, 2) + '\n');

  return {
    carId: CAR_ID,
    outDir,
    partCount: partNames.length,
    partMismatch,
    report,
  };
}
