// Cabin interior for the Scorpione RS (seats, dash, wheel, console). Sized for
// the low 1.10-1.14 m roof so nothing pokes through glass or roof skin.
import {
  V, clamp, lerp, smoothstep, MeshBuilder, makeObject, sweepProfileGeo, panelGeo, chamferBoxGeo,
  cylinderGeo, eulerMat, beamGeo,
} from 'lib.js';
import { halfWidth, topSurfaceZ } from 'design.js';
import { MOUNTS } from 'mounts.js';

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

  // Floor, transmission tunnel, firewall and rear bulkhead.
  mb.addGeo(chamferBoxGeo([0, -0.10, 0.272], [1.34, 1.58, 0.04], 0.012), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, 0.02, 0.355], [0.22, 1.20, 0.13], 0.030), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, 0.635, 0.560], [1.30, 0.07, 0.56], 0.020), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, -0.880, 0.560], [1.22, 0.065, 0.58], 0.020), 'interior_dark');

  // Dark deck over the body shoulder/deck under the cabin so no body paint
  // shows through the glass or when a door/fender is dented.
  mb.addGeo(panelGeo(12, 30, (u, v) => {
    const y = -1.270 + (0.600 + 1.270) * v;
    const hw = 0.84 * halfWidth(y);
    // Taper the rear corners inboard so the deck stays tucked under the rear
    // glass and C-pillar sail instead of poking through the shoulder.
    const lim = lerp(0.575, hw, smoothstep(-1.270, -0.780, y));
    const x = (u * 2 - 1) * Math.min(hw, lim);
    return [x, y, topSurfaceZ(y, x) + 0.007];
  }, [0, 0, -0.014]), 'interior_dark');

  // Dashboard: main body, top pad, binnacle, vents and glovebox trim.
  mb.addGeo(chamferBoxGeo([0, 0.470, 0.785], [1.30, 0.20, 0.15], 0.030), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, 0.485, 0.876], [1.32, 0.19, 0.038], 0.016), 'interior_dark');
  mb.addGeo(chamferBoxGeo([-0.36, 0.455, 0.888], [0.34, 0.11, 0.074], 0.022), 'interior_dark');
  for (const vx of [-0.55, 0.55]) {
    mb.addGeo(chamferBoxGeo([vx, 0.354, 0.848], [0.16, 0.022, 0.052], 0.010), 'grille_dark');
  }
  mb.addGeo(chamferBoxGeo([0.36, 0.354, 0.800], [0.38, 0.020, 0.100], 0.012), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0.36, 0.344, 0.826], [0.32, 0.014, 0.018], 0.005), 'chrome');

  // Instrument gauges (facing the driver, -Y).
  for (const gx of [-0.430, -0.290]) {
    mb.addGeo(cylinderGeo([gx, 0.420, 0.886], [gx, 0.394, 0.886], 0.050, 0.047, 18), 'chrome');
    mb.addGeo(cylinderGeo([gx, 0.394, 0.886], [gx, 0.389, 0.886], 0.041, 0.039, 18), 'glass_dark');
    mb.addGeo(chamferBoxGeo([gx + 0.009, 0.386, 0.895], [0.007, 0.006, 0.040], 0.002, eulerMat(0, 0, -0.55)), 'chrome');
  }
  for (const gx of [-0.500, -0.232]) {
    mb.addGeo(cylinderGeo([gx, 0.420, 0.886], [gx, 0.402, 0.886], 0.026, 0.024, 12), 'chrome');
    mb.addGeo(cylinderGeo([gx, 0.402, 0.886], [gx, 0.399, 0.886], 0.020, 0.019, 12), 'glass_dark');
  }

  // Steering wheel: rim, three spokes, hub and column.
  const wc = [-0.36, 0.270, 0.840];
  const wn = V.norm([0, -0.92, 0.39]);
  mb.addGeo(torusGeo(wc, wn, 0.172, 0.018, 18, 6), 'rubber');
  const wu = [1, 0, 0];
  const wv = V.cross(wn, wu);
  for (const ang of [Math.PI / 2, Math.PI * 7 / 6, Math.PI * 11 / 6]) {
    const radial = V.add(V.mul(wu, Math.cos(ang)), V.mul(wv, Math.sin(ang)));
    const p0 = V.add(wc, V.mul(radial, 0.044));
    const p1 = V.add(wc, V.mul(radial, 0.171));
    mb.addGeo(beamGeo(p0, p1, 0.034, 0.015, 0.006, wn), 'rim_steel');
  }
  mb.addGeo(cylinderGeo(V.sub(wc, V.mul(wn, 0.025)), V.add(wc, V.mul(wn, 0.040)), 0.055, 0.043, 14), 'chrome');
  mb.addGeo(cylinderGeo(V.sub(wc, V.mul(wn, 0.290)), V.sub(wc, V.mul(wn, 0.020)), 0.034, 0.030, 12), 'steel_dark');

  // Centre console, shifter and armrest.
  mb.addGeo(chamferBoxGeo([0, 0.020, 0.370], [0.205, 0.72, 0.22], 0.030), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, -0.130, 0.495], [0.215, 0.30, 0.052], 0.020), 'interior_dark');
  mb.addGeo(cylinderGeo([0, -0.010, 0.470], [0, -0.075, 0.615], 0.014, 0.013, 10), 'chrome');
  mb.addGeo(cylinderGeo([0, -0.082, 0.628], [0, -0.092, 0.654], 0.028, 0.026, 12), 'interior_dark');
  for (const gx of [-0.045, 0.045]) {
    mb.addGeo(cylinderGeo([gx, 0.270, 0.492], [gx - 0.01, 0.258, 0.507], 0.030, 0.028, 12), 'chrome');
    mb.addGeo(cylinderGeo([gx - 0.01, 0.258, 0.507], [gx - 0.012, 0.254, 0.510], 0.023, 0.022, 12), 'grille_dark');
  }

  // Front bucket seats with bolsters and headrests.
  for (const sx of [-0.36, 0.36]) {
    mb.addGeo(chamferBoxGeo([sx, 0.060, 0.862], [0.44, 0.48, 0.10], 0.032), 'interior_dark');
    for (const bx of [-0.205, 0.205]) {
      mb.addGeo(chamferBoxGeo([sx + bx, 0.060, 0.912], [0.068, 0.44, 0.090], 0.022), 'interior_dark');
    }
    mb.addGeo(chamferBoxGeo([sx, -0.180, 0.888], [0.42, 0.110, 0.330], 0.032, eulerMat(0.20, 0, 0)), 'interior_dark');
    for (const bx of [-0.195, 0.195]) {
      mb.addGeo(chamferBoxGeo([sx + bx, -0.160, 0.878], [0.058, 0.125, 0.260], 0.022, eulerMat(0.20, 0, 0)), 'interior_dark');
    }
    mb.addGeo(chamferBoxGeo([sx, -0.245, 1.022], [0.205, 0.085, 0.080], 0.026, eulerMat(0.20, 0, 0)), 'interior_dark');
  }

  // Low rear bench under the fastback glass (no tall headrests poking through).
  mb.addGeo(chamferBoxGeo([0, -0.600, 0.858], [1.06, 0.40, 0.10], 0.032), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, -0.770, 0.888], [1.06, 0.100, 0.200], 0.032, eulerMat(0.22, 0, 0)), 'interior_dark');

  // Rear-view mirror, sun visors and pedals.
  mb.addGeo(beamGeo([0, 0.115, 1.090], [0, 0.160, 1.045], 0.030, 0.016, 0.005), 'grille_dark');
  mb.addGeo(chamferBoxGeo([0, 0.162, 1.035], [0.200, 0.022, 0.058], 0.014), 'interior_dark');
  mb.addGeo(chamferBoxGeo([0, 0.162, 1.030], [0.178, 0.010, 0.044], 0.004), 'glass_dark');
  for (const side of [-1, 1]) {
    mb.addGeo(chamferBoxGeo([side * 0.30, 0.000, 1.064], [0.32, 0.095, 0.020], 0.013, eulerMat(0.08, 0, 0)), 'interior_dark');
  }
  for (const [px, pw] of [[-0.46, 0.075], [-0.36, 0.060], [-0.27, 0.050]]) {
    mb.addGeo(chamferBoxGeo([px, 0.520, 0.390], [pw, 0.020, 0.100], 0.008, eulerMat(0.32, 0, 0)), 'rim_steel');
  }

  return makeObject('interior', mb, { origin: MOUNTS.interior.pivot });
}
