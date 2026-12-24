// Bolt-on body panels for the Scorpione RS: flared rally fenders, doors and
// rocker skirts. Every panel references the body shell side curves so it seats
// flush against the master shell.
import {
  V, clamp, lerp, smoothstep, MeshBuilder, makeObject, panelGeo, chamferBoxGeo,
  cylinderGeo, roundedRectProfile, sweepProfileGeo, loftRingsGeo,
} from 'lib.js';
import { DIM, sidePoint } from 'design.js';
import {
  Z_BASE, sideOffsetPoint, sideVAtZ, sideSuffix, outerSideX,
  pathSweep, pushVerts, dentList,
} from 'surfaces.js';

// ---------------------------------------------------------------- fenders ---
export function buildFender(side, axle, damaged) {
  const wheelY = axle === 'front' ? DIM.frontAxleY : DIM.rearAxleY;
  const zc = DIM.wheelRadius;
  const Ra = DIM.archRadius;
  const name = `fender_${axle === 'front' ? 'f' : 'r'}${sideSuffix(side)}`;
  const mb = new MeshBuilder();
  const y0 = axle === 'front' ? 0.775 : -1.995;
  const y1 = axle === 'front' ? 2.032 : -0.840;
  const LIP_X = 0.972;

  // Outer fender skin: lower edge follows the wheel arch, radial flare blends
  // smoothly into the body shoulder.
  const skinFn = (u, v) => {
    const y = lerp(y0, y1, u);
    const dy = y - wheelY;
    let zLow = Z_BASE;
    if (Math.abs(dy) < Ra) {
      zLow = Math.max(Z_BASE, zc + Math.sqrt(Math.max(0, Ra * Ra - dy * dy)));
    }
    const vLow = sideVAtZ(y, zLow);
    const vv = lerp(vLow, 0.996, v);
    const p = sideOffsetPoint(side, y, vv, 0.004);
    const r = Math.hypot(dy, p[2] - zc);
    const f = clamp(1 - smoothstep(Ra + 0.004, Ra + 0.105, r), 0, 1);
    const ax = Math.abs(p[0]) + (LIP_X - Math.abs(p[0])) * f;
    return [side * ax, y, p[2]];
  };
  mb.addGeo(panelGeo(38, 12, skinFn, [-side * 0.024, 0, 0]), 'paint_primary');

  // Rolled wheel-arch lip following the circle.
  const arcFrames = [];
  const arcProfile = [
    [0.952, 0.005], [0.967, 0.008], [0.977, 0.002], [0.974, -0.009],
    [0.963, -0.018], [0.948, -0.021], [0.938, -0.013], [0.943, -0.001],
  ].map(([x, r]) => [side * x, r]);
  const nArc = 32;
  for (let k = 0; k <= nArc; k++) {
    const th = -0.055 + (Math.PI + 0.11) * (k / nArc);
    const c = Math.cos(th), s = Math.sin(th);
    arcFrames.push({
      o: [0, wheelY + c * Ra, zc + s * Ra],
      u: [1, 0, 0],
      v: [0, c, s],
    });
  }
  mb.addGeo(sweepProfileGeo(arcProfile, arcFrames, false), 'paint_primary');

  // Dark wheel tub behind the lip.
  const tubProfile = [
    [side * 0.680, -0.026], [side * 0.955, -0.026],
    [side * 0.955, 0.002], [side * 0.680, 0.002],
  ];
  mb.addGeo(sweepProfileGeo(tubProfile, arcFrames, false), 'grille_dark');

  // Narrow dark arch gasket tucked between lip and skin.
  const gasketProfile = [
    [side * 0.940, 0.000], [side * 0.962, -0.003],
    [side * 0.962, -0.012], [side * 0.940, -0.012],
  ];
  mb.addGeo(sweepProfileGeo(gasketProfile, arcFrames, false), 'grille_dark');

  if (damaged) {
    const dents = {
      fender_fl: [
        [[-0.855, 1.700, 0.520], 0.28, 0.040, [1, 0, -0.15], 1.9],
        [[-0.862, 0.850, 0.470], 0.18, 0.018, [1, 0.1, -0.1], 2.1],
      ],
      fender_fr: [[[0.850, 1.800, 0.505], 0.28, 0.032, [-1, 0.2, -0.25], 2.0]],
      fender_rl: [[[-0.890, -1.760, 0.650], 0.32, 0.038, [1, 0.2, -0.15], 1.9]],
      fender_rr: [
        [[0.892, -1.800, 0.660], 0.30, 0.036, [-1, 0.15, -0.20], 1.9],
        [[0.878, -1.060, 0.775], 0.26, 0.030, [-1, 0.05, -0.2], 2.0],
      ],
    };
    dentList(mb, dents[name]);
  }
  return makeObject(name, mb, { origin: [side * 0.94, wheelY, zc] });
}

// ------------------------------------------------------------------ doors ---
export function buildDoor(side, damaged) {
  const name = side < 0 ? 'door_fl' : 'door_fr';
  const mb = new MeshBuilder();
  const yRear = -0.835, yFront = 0.760;

  const surf = (yA, yB, vLowFn, vHigh, off) => (u, v) => {
    const y = lerp(yA, yB, u);
    const vv = lerp(vLowFn(y), vHigh, v);
    return sideOffsetPoint(side, y, vv, off);
  };
  const doorVBot = (y) => sideVAtZ(y, 0.336);
  const bandVBot = (y) => sideVAtZ(y, 0.333);

  // Dark shut-line backing slightly larger than the skin.
  mb.addGeo(panelGeo(30, 14, surf(yRear - 0.012, yFront + 0.012, bandVBot, 0.994, 0.004), [-side * 0.018, 0, 0]), 'grille_dark');
  // Lower two-tone band.
  mb.addGeo(panelGeo(30, 4, surf(yRear + 0.014, yFront - 0.014, bandVBot, 0.258, 0.010), [-side * 0.024, 0, 0]), 'paint_secondary');
  // Main painted door skin.
  mb.addGeo(panelGeo(30, 15, surf(yRear, yFront, () => 0.257, 0.986, 0.010), [-side * 0.028, 0, 0]), 'paint_primary');
  // Chrome beltline strip along the glass sill.
  mb.addGeo(panelGeo(26, 2, surf(yRear + 0.037, yFront - 0.024, () => 0.950, 0.980, 0.015), [-side * 0.006, 0, 0]), 'chrome');

  // Door handle and lock cylinder.
  const ph = sideOffsetPoint(side, -0.560, 0.825, 0.024);
  mb.addGeo(chamferBoxGeo([ph[0], -0.560, ph[2]], [0.026, 0.142, 0.028], 0.008), 'chrome');
  const pl = sideOffsetPoint(side, -0.700, 0.780, 0.018);
  mb.addGeo(cylinderGeo([pl[0] - side * 0.010, -0.700, pl[2]], [pl[0] + side * 0.012, -0.700, pl[2]], 0.015, 0.012, 10), 'chrome');

  // Inner trim card, armrest, release handle and speaker.
  mb.addGeo(panelGeo(20, 11, surf(yRear + 0.03, yFront - 0.04, () => 0.07, 0.90, -0.036), [-side * 0.014, 0, 0]), 'interior_dark');
  const pa = sidePoint(side, -0.06, 0.72);
  mb.addGeo(chamferBoxGeo([side * (Math.abs(pa[0]) - 0.070), -0.06, pa[2]], [0.055, 0.54, 0.058], 0.018), 'interior_dark');
  const pr = sidePoint(side, 0.42, 0.80);
  mb.addGeo(chamferBoxGeo([side * (Math.abs(pr[0]) - 0.058), 0.42, pr[2]], [0.024, 0.14, 0.032], 0.008), 'chrome');
  const ps = sidePoint(side, 0.46, 0.36);
  mb.addGeo(cylinderGeo([side * (Math.abs(ps[0]) - 0.042), 0.46, ps[2]], [side * (Math.abs(ps[0]) - 0.062), 0.46, ps[2]], 0.074, 0.070, 18), 'chrome');
  mb.addGeo(cylinderGeo([side * (Math.abs(ps[0]) - 0.048), 0.46, ps[2]], [side * (Math.abs(ps[0]) - 0.066), 0.46, ps[2]], 0.060, 0.058, 16), 'grille_dark');

  if (damaged) {
    if (side < 0) {
      dentList(mb, [
        [[-0.875, -0.44, 0.600], 0.24, 0.022, [1, 0.06, -0.10], 2.1],
        [[-0.868, -0.26, 0.640], 0.18, 0.013, [1, -0.1, -0.05], 2.3],
        [[-0.850, 0.12, 0.695], 0.20, 0.014, [1, 0, -0.08], 2.3],
      ]);
    } else {
      dentList(mb, [
        [[0.870, 0.10, 0.615], 0.24, 0.024, [-1, 0, -0.08], 2.1],
        [[0.868, -0.10, 0.660], 0.18, 0.013, [-1, 0.08, -0.10], 2.3],
        [[0.852, -0.60, 0.540], 0.20, 0.014, [-1, 0.1, -0.12], 2.3],
      ]);
    }
  }
  const hx = sidePoint(side, yFront, 0.55)[0];
  const origin = [hx, yFront, 0.58];
  const ob = makeObject(name, mb, { origin });
  if (damaged) {
    if (side < 0) {
      // Hinged at the front: rear edge swings outward slightly.
      ob.rotation_euler = [0.0, 0.0, -0.028];
    } else {
      ob.rotation_euler = [0.0, 0.0, 0.005];
    }
  }
  return ob;
}

// ----------------------------------------------------- rocker skirts --------
export function buildRocker(side, damaged) {
  const name = side < 0 ? 'rocker_l' : 'rocker_r';
  const mb = new MeshBuilder();
  const y0 = -0.845, y1 = 0.785;
  const nStations = 22;
  const rings = [];
  for (let k = 0; k <= nStations; k++) {
    const y = lerp(y0, y1, k / nStations);
    const edge = Math.min(y - y0, y1 - y);
    const f = 0.25 + 0.75 * smoothstep(0.0, 0.15, edge);
    // Follow the local body curve at every height instead of a constant base
    // so the skirt hugs the tapering lower body instead of reading as a plank.
    const prof = [
      [outerSideX(y, 0.348) + 0.004, 0.348],
      [outerSideX(y, 0.344) + 0.008 * f, 0.344],
      [outerSideX(y, 0.322) + 0.011 * f, 0.322],
      [outerSideX(y, 0.294) + 0.012 * f, 0.294],
      [outerSideX(y, 0.268) + 0.009 * f, 0.268],
      [outerSideX(y, 0.250) + 0.004, 0.250],
      [outerSideX(y, 0.252) - 0.030, 0.252],
      [outerSideX(y, 0.300) - 0.038, 0.300],
    ];
    rings.push(prof.map(([x, z]) => [side * x, y, z]));
  }
  const segMats = [
    'paint_secondary', 'paint_secondary', 'paint_secondary', 'paint_secondary',
    'steel_dark', 'grille_dark', 'grille_dark', 'grille_dark',
  ];
  mb.addGeo(loftRingsGeo(rings, true, true, segMats), 'paint_secondary');

  // Slim dark seam strip tucked along the top edge of the skirt.
  const path = [];
  for (let k = 0; k <= 18; k++) {
    const y = lerp(-0.795, 0.735, k / 18);
    const x = outerSideX(y, 0.347) + 0.006;
    path.push([side * x, y]);
  }
  mb.addGeo(pathSweep(path, 0.347, roundedRectProfile(-0.003, 0.003, -0.003, 0.003, 0.001)), 'grille_dark');

  if (damaged) {
    if (side < 0) {
      dentList(mb, [[[-0.78, -0.36, 0.300], 0.24, 0.024, [1, 0, 0], 2.1]]);
    } else {
      dentList(mb, [[[0.78, 0.42, 0.305], 0.24, 0.020, [-1, 0, 0], 2.1]]);
    }
  }
  return makeObject(name, mb, { origin: [side * 0.86, 0.0, 0.29] });
}
