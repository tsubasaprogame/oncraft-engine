// Cabin interior for the Vandal Coupe (seats, dash, wheel, console).
import {
  V, clamp, lerp, smoothstep, MeshBuilder, makeObject, sweepProfileGeo, panelGeo, chamferBoxGeo,
  cylinderGeo, eulerMat, beamGeo,
} from 'lib.js';
import { halfWidth, topSurfaceZ } from 'design.js';

function torusGeo(center, normal, R, r, segU = 16, segV = 6) {
  const n = V.norm(normal);
  let u = [1, 0, 0];
  if (Math.abs(V.dot(n, u)) > 0.9) u = [0, 0, 1];
  u = V.norm(V.sub(u, V.mul(n, V.dot(u, n))));
  const v = V.cross(n, u);
  const frames = [];
  for (let k = 0; k < segU; k++) {
    const a = (k / segU) * Math.PI * 2;
    const radial = V.add(V.mul(u, Math.cos(a)), V.mul(v, Math.sin(a)));
    frames.push({ o: V.add(center, V.mul(radial, R)), u: radial, v: n });
  }
  const profile = [];
  for (let j = 0; j < segV; j++) {
    const b = (j / segV) * Math.PI * 2;
    profile.push([r * Math.cos(b), r * Math.sin(b)]);
  }
  return sweepProfileGeo(profile, frames, true);
}

export function buildInterior() {
  const mb = new MeshBuilder();

  // Floor, transmission tunnel, firewall and rear parcel shelf.
  mb.addGeo(chamferBoxGeo([0, -0.18, 0.275], [1.38, 1.70, 0.04], 0.012), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, -0.02, 0.360], [0.24, 1.32, 0.14], 0.030), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, 0.770, 0.600], [1.34, 0.08, 0.62], 0.020), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, -1.060, 0.875], [1.24, 0.26, 0.036], 0.014), 'interior_dark');

  // Dark deck over the body shoulder/deck under the cabin so no body paint
  // shows through the glass or when a door/fender is dented.
  mb.addGeo(panelGeo(12, 28, (u, v) => {
    const y = -1.165 + (0.842 + 1.165) * v;
    const hw = 0.84 * halfWidth(y);
    // Taper the rear corners inboard so the deck stays tucked under the rear
    // glass and C-pillar sail instead of poking through the shoulder.
    const lim = lerp(0.580, hw, smoothstep(-1.165, -0.72, y));
    const x = (u * 2 - 1) * Math.min(hw, lim);
    return [x, y, topSurfaceZ(y, x) + 0.007];
  }, [0, 0, -0.014]), 'interior_dark');

  // Dashboard: main body, top pad, binnacle, vents and glovebox trim.
  mb.addGeo(chamferBoxGeo([0, 0.700, 0.800], [1.36, 0.22, 0.15], 0.030), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, 0.712, 0.886], [1.38, 0.20, 0.042], 0.016), 'interior_dark');
  mb.addGeo(chamferBoxGeo([-0.36, 0.680, 0.902], [0.36, 0.12, 0.092], 0.022), 'interior_dark');
  for (const vx of [-0.56, 0.56]) {
    mb.addGeo(chamferBoxGeo([vx, 0.598, 0.862], [0.17, 0.022, 0.055], 0.010), 'grille_dark');
  }
  mb.addGeo(chamferBoxGeo([0.36, 0.596, 0.820], [0.40, 0.020, 0.105], 0.012), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0.36, 0.584, 0.844], [0.34, 0.014, 0.018], 0.005), 'chrome');

  // Instrument gauges (facing the driver, -Y).
  for (const gx of [-0.435, -0.285]) {
    mb.addGeo(cylinderGeo([gx, 0.660, 0.902], [gx, 0.634, 0.902], 0.057, 0.054, 18), 'chrome');
    mb.addGeo(cylinderGeo([gx, 0.634, 0.902], [gx, 0.629, 0.902], 0.047, 0.045, 18), 'glass_dark');
    mb.addGeo(chamferBoxGeo([gx + 0.010, 0.626, 0.911], [0.008, 0.006, 0.046], 0.002, eulerMat(0, 0, -0.55)), 'chrome');
  }
  for (const gx of [-0.50, -0.22]) {
    mb.addGeo(cylinderGeo([gx, 0.660, 0.902], [gx, 0.642, 0.902], 0.030, 0.028, 12), 'chrome');
    mb.addGeo(cylinderGeo([gx, 0.642, 0.902], [gx, 0.639, 0.902], 0.023, 0.022, 12), 'glass_dark');
  }

  // Steering wheel: rim, three spokes, hub and column.
  const wc = [-0.36, 0.432, 0.872];
  const wn = V.norm([0, -0.92, 0.39]);
  mb.addGeo(torusGeo(wc, wn, 0.176, 0.018, 18, 6), 'rubber');
  const wu = [1, 0, 0];
  const wv = V.cross(wn, wu);
  for (const ang of [Math.PI / 2, Math.PI * 7 / 6, Math.PI * 11 / 6]) {
    const radial = V.add(V.mul(wu, Math.cos(ang)), V.mul(wv, Math.sin(ang)));
    const p0 = V.add(wc, V.mul(radial, 0.045));
    const p1 = V.add(wc, V.mul(radial, 0.175));
    mb.addGeo(beamGeo(p0, p1, 0.034, 0.015, 0.006, wn), 'rim_steel');
  }
  mb.addGeo(cylinderGeo(V.sub(wc, V.mul(wn, 0.025)), V.add(wc, V.mul(wn, 0.040)), 0.056, 0.044, 14), 'chrome');
  mb.addGeo(cylinderGeo(V.sub(wc, V.mul(wn, 0.330)), V.sub(wc, V.mul(wn, 0.020)), 0.034, 0.030, 12), 'steel_dark');

  // Centre console, shifter and armrest.
  mb.addGeo(chamferBoxGeo([0, 0.060, 0.375], [0.210, 0.80, 0.23], 0.030), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, -0.14, 0.505], [0.220, 0.32, 0.055], 0.020), 'interior_dark');
  mb.addGeo(cylinderGeo([0, 0.020, 0.480], [0, -0.045, 0.635], 0.014, 0.013, 10), 'chrome');
  mb.addGeo(cylinderGeo([0, -0.052, 0.648], [0, -0.062, 0.675], 0.028, 0.026, 12), 'interior_dark');
  for (const gx of [-0.045, 0.045]) {
    mb.addGeo(cylinderGeo([gx, 0.330, 0.505], [gx - 0.01, 0.318, 0.520], 0.030, 0.028, 12), 'chrome');
    mb.addGeo(cylinderGeo([gx - 0.01, 0.318, 0.520], [gx - 0.012, 0.314, 0.523], 0.023, 0.022, 12), 'grille_dark');
  }

  // Front bucket seats with bolsters and headrests.
  for (const sx of [-0.36, 0.36]) {
    mb.addGeo(chamferBoxGeo([sx, -0.030, 0.880], [0.46, 0.50, 0.11], 0.032), 'interior_dark');
    for (const bx of [-0.215, 0.215]) {
      mb.addGeo(chamferBoxGeo([sx + bx, -0.030, 0.935], [0.070, 0.46, 0.095], 0.022), 'interior_dark');
    }
    mb.addGeo(chamferBoxGeo([sx, -0.305, 0.955], [0.44, 0.115, 0.42], 0.032, eulerMat(0.18, 0, 0)), 'interior_dark');
    for (const bx of [-0.205, 0.205]) {
      mb.addGeo(chamferBoxGeo([sx + bx, -0.285, 0.935], [0.060, 0.130, 0.31], 0.022, eulerMat(0.18, 0, 0)), 'interior_dark');
    }
    mb.addGeo(chamferBoxGeo([sx, -0.385, 1.145], [0.220, 0.090, 0.090], 0.028, eulerMat(0.18, 0, 0)), 'interior_dark');
  }

  // Low rear bench tucked under the fastback glass (no tall headrests poking through).
  mb.addGeo(chamferBoxGeo([0, -0.660, 0.875], [1.16, 0.42, 0.11], 0.032), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, -0.810, 0.905], [1.16, 0.105, 0.23], 0.032, eulerMat(0.22, 0, 0)), 'interior_dark');

  // Rear-view mirror, sun visors and pedals.
  mb.addGeo(beamGeo([0, 0.230, 1.245], [0, 0.280, 1.190], 0.030, 0.016, 0.005), 'grille_dark');
  mb.addGeo(chamferBoxGeo([0, 0.282, 1.175], [0.20, 0.022, 0.060], 0.014), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, 0.282, 1.170], [0.18, 0.010, 0.046], 0.004), 'glass_dark');
  for (const side of [-1, 1]) {
    mb.addGeo(chamferBoxGeo([side * 0.32, 0.235, 1.235], [0.34, 0.020, 0.095], 0.014, eulerMat(0.10, 0, 0)), 'interior_dark');
  }
  for (const [px, pw] of [[-0.46, 0.075], [-0.36, 0.060], [-0.27, 0.050]]) {
    mb.addGeo(chamferBoxGeo([px, 0.620, 0.400], [pw, 0.020, 0.105], 0.008, eulerMat(0.32, 0, 0)), 'rim_steel');
  }

  return makeObject('interior', mb, { origin: [0, -0.10, 0.80] });
}
