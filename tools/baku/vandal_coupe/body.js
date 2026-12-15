// Vandal Coupe body shell, hood, trunk and roof.
import {
  V, clamp, lerp, smoothstep, MeshBuilder, makeObject, loftRingsGeo, panelGeo,
  chamferBoxGeo, cylinderGeo, beamGeo, smoothByAngle,
} from 'lib.js';
import { DIM, halfWidth, halfSection, topSurfaceZ } from 'design.js';
import {
  Z_BASE, SHELL_Y, shoulderTopZ, pushVerts, dentList,
  roofSurface, ROOF_X, ROOF_Y0, ROOF_Y1, wsPoint, WS_N,
} from 'surfaces.js';
import { buildEngine, buildUnderbody, buildExhaust } from 'mechanical.js';
import { buildFender, buildDoor, buildRocker } from 'panels.js';
import { buildCabinFrame, buildGlass } from 'cabin.js';
import {
  buildBumpers, buildGrille, buildHeadlights, buildTaillights, buildMirrors, buildSpoiler,
} from 'details.js';
import { buildInterior } from 'interior.js';

// ------------------------------------------------------------ body shell ----
const BAY_Y0 = 0.905, BAY_Y1 = 2.055, RECESS_X = 0.635;
const RING_N = 30;

function cornerTaper(v, d = 0.06) {
  return smoothstep(0, d, v) * smoothstep(0, d, 1 - v);
}

function hoodSpan(y, v) {
  return 0.905 * halfWidth(y) * (0.86 + 0.14 * cornerTaper(v));
}

const TRUNK_Y_REAR = -2.100, TRUNK_Y_FRONT = -1.194;
function trunkSpan(y) {
  const edge = Math.min(y - TRUNK_Y_REAR, TRUNK_Y_FRONT - y);
  const taper = smoothstep(0, 0.075, edge);
  return 0.905 * halfWidth(y) * (0.95 + 0.05 * taper);
}

function buildShellRing(y) {
  const { pts, W, zT } = halfSection(y);
  const ring = [];
  for (let i = 0; i <= 10; i++) ring.push([pts[i][0], y, pts[i][1]]);
  ring.push([pts[11][0], y, pts[11][1]]);                 // 11
  ring.push([pts[12][0], y, pts[12][1]]);                 // 12
  ring.push([0.46 * W, y, shoulderTopZ(y, 0.46 * W)]);    // 13
  ring.push([0.22 * W, y, shoulderTopZ(y, 0.22 * W)]);    // 14
  ring.push([0, y, zT + 0.024]);                          // 15
  ring.push([-0.22 * W, y, shoulderTopZ(y, 0.22 * W)]);   // 16
  ring.push([-0.46 * W, y, shoulderTopZ(y, 0.46 * W)]);   // 17
  ring.push([-pts[12][0], y, pts[12][1]]);                // 18
  ring.push([-pts[11][0], y, pts[11][1]]);                // 19
  for (let i = 10; i >= 1; i--) ring.push([-pts[i][0], y, pts[i][1]]); // 20..29

  // Engine bay trough under the hood (blended in/out at the cowl and nose).
  const bayF = smoothstep(BAY_Y0 - 0.030, BAY_Y0 + 0.035, y) *
    (1 - smoothstep(BAY_Y1 - 0.035, BAY_Y1 + 0.030, y));
  if (bayF > 0) {
    const xLip = 0.80 * W;
    const targets = {
      12: [xLip, shoulderTopZ(y, xLip)],
      13: [0.61 * W, 0.455],
      14: [0.30 * W, 0.447],
      15: [0, 0.443],
      16: [-0.30 * W, 0.447],
      17: [-0.61 * W, 0.455],
      18: [-xLip, shoulderTopZ(y, xLip)],
    };
    for (const key of Object.keys(targets)) {
      const k = Number(key);
      const t = targets[key];
      ring[k] = [lerp(ring[k][0], t[0], bayF), y, lerp(ring[k][2], t[1], bayF)];
    }
  }

  // Wheel-well recess pulling the inner arch wall inboard behind the tire.
  const flags = new Array(RING_N).fill(0);
  const zc = DIM.wheelRadius, Ra = DIM.archRadius;
  for (let i = 1; i <= 10; i++) {
    const x = Math.abs(ring[i][0]), z = ring[i][2];
    if (x <= RECESS_X + 0.015) continue;
    let f = 0;
    for (const ay of [DIM.frontAxleY, DIM.rearAxleY]) {
      const d = Math.hypot(y - ay, z - zc);
      const g = 1 - smoothstep(Ra - 0.085, Ra - 0.012, d);
      if (g > f) f = g;
    }
    if (f <= 0.001) continue;
    const x2 = lerp(x, RECESS_X, f);
    const sx = ring[i][0] >= 0 ? 1 : -1;
    ring[i] = [sx * x2, y, z];
    ring[RING_N - i] = [-sx * x2, y, z];
    flags[i] = f;
    flags[RING_N - i] = f;
  }
  return { ring, flags, bayF };
}

function buildBodyShell(damaged) {
  const mb = new MeshBuilder();
  const stations = SHELL_Y.map(buildShellRing);
  const rings = stations.map((s) => s.ring);
  const faceMat = (i, j) => {
    const jn = (j + 1) % RING_N;
    const a = stations[i], b = stations[i + 1];
    const avg = (a.flags[j] + a.flags[jn] + b.flags[j] + b.flags[jn]) * 0.25;
    if (avg > 0.42) return 'grille_dark';
    if (a.bayF > 0.42 && b.bayF > 0.42 && j >= 12 && j <= 17) return 'steel_dark';
    if ((j === 3 || j === 4 || j === 25 || j === 26) && avg < 0.08) return 'paint_secondary';
    return null;
  };
  mb.addGeo(loftRingsGeo(rings, true, true, faceMat), 'paint_primary');

  // Floor pan under the cabin.
  mb.addGeo(chamferBoxGeo([0, 0, 0.228], [1.42, 4.00, 0.036], 0.010), 'steel_dark');

  // Cowl panel between hood and windshield.
  mb.addGeo(panelGeo(14, 3, (u, v) => {
    const y = lerp(0.806, 0.872, v);
    const x = (2 * u - 1) * 0.86 * halfWidth(y);
    return [x, y, shoulderTopZ(y, x) + 0.004];
  }, [0, 0, -0.014]), 'grille_dark');

  // Two wipers parked along the windshield base.
  const wiper = (u0, v0, u1, v1) => {
    const a = wsPoint(u0, v0), b = wsPoint(u1, v1);
    const p0 = V.add(a, V.mul(WS_N, 0.009));
    const p1 = V.add(b, V.mul(WS_N, 0.009));
    mb.addGeo(beamGeo(p0, p1, 0.020, 0.009, 0.003), 'grille_dark');
  };
  wiper(0.14, 0.030, 0.46, 0.100);
  wiper(0.86, 0.030, 0.54, 0.100);

  // Rear glass base rubber seal, seated over the rear edge of the trunk lid.
  mb.addGeo(panelGeo(16, 3, (u, v) => {
    const y = lerp(-1.210, -1.180, v);
    const x = (2 * u - 1) * 0.632;
    return [x, y, shoulderTopZ(y, x) + 0.012];
  }, [0, 0, -0.014]), 'grille_dark');

  if (damaged) {
    dentList(mb, [
      [[-0.46, -2.305, 0.770], 0.34, 0.022, [0, 1, -0.05], 2.0],
      [[-0.40, 2.295, 0.710], 0.26, 0.016, [0.1, -1, -0.25], 2.0],
    ]);
  }
  return makeObject('body_shell', mb, { origin: [0, 0, 0] });
}

// ------------------------------------------------------- deck panels ---------
// Dark backing slightly larger than a top panel; moves with the panel and
// leaves a crisp dark shut line around its edge when closed.
function addDeckBacking(mb, y0, y1, spanFn) {
  // Dense sampling and a 5.5 mm seat keep the dark backing above the lofted
  // shell (which has its own kink stations) so it cannot z-fight the paint.
  mb.addGeo(panelGeo(40, 24, (u, v) => {
    const y = lerp(y0, y1, v);
    const x = (2 * u - 1) * spanFn(y, v) * 1.016;
    return [x, y, shoulderTopZ(y, x) + 0.0055];
  }, [0, 0, -0.012]), 'grille_dark');
}

// ------------------------------------------------------------------ hood ----
function buildHood(damaged) {
  const mb = new MeshBuilder();
  const yRear = 0.872, yFront = 2.100;
  addDeckBacking(mb, yRear - 0.012, yFront + 0.012, (y, v) => hoodSpan(y, v) + 0.008);
  mb.addGeo(panelGeo(18, 26, (u, v) => {
    const y = lerp(yRear, yFront, v);
    const x = (2 * u - 1) * hoodSpan(y, v);
    return [x, y, shoulderTopZ(y, x) + 0.009];
  }, [0, 0, -0.015]), 'paint_primary');

  // Twin continuous livery stripes.
  for (const cx of [-0.280, 0.280]) {
    mb.addGeo(panelGeo(3, 18, (u, v) => {
      const y = lerp(0.905, 2.060, v);
      const x = cx + (u * 2 - 1) * 0.062;
      return [x, y, shoulderTopZ(y, x) + 0.013];
    }, [0, 0, -0.007]), 'paint_secondary');
  }

  // Low, wide shaker scoop between the stripes.
  const scoopStations = [
    [1.290, 0.075, 0.008], [1.365, 0.132, 0.022], [1.475, 0.166, 0.033],
    [1.620, 0.172, 0.037], [1.760, 0.168, 0.034], [1.845, 0.154, 0.027],
  ];
  const scoopShape = [
    [-1.0, -0.25], [-1.0, 0.42], [-0.84, 0.78], [-0.52, 0.96], [-0.18, 1.0],
    [0.18, 1.0], [0.52, 0.96], [0.84, 0.78], [1.0, 0.42], [1.0, -0.25],
  ];
  const scoopRings = scoopStations.map(([y, w, H]) => {
    const baseZ = shoulderTopZ(y, 0) + 0.007;
    return scoopShape.map(([u, v]) => [u * w, y, baseZ + v * H]);
  });
  mb.addGeo(loftRingsGeo(scoopRings, true, true), 'paint_primary');
  const mouthZ = shoulderTopZ(1.845, 0) + 0.007 + 0.027 * 0.36;
  mb.addGeo(chamferBoxGeo([0, 1.853, mouthZ], [0.242, 0.016, 0.024], 0.007), 'grille_dark');

  // Three vent slats near the cowl on each side.
  for (const side of [-1, 1]) {
    for (const ly of [0.960, 1.016, 1.072]) {
      const lx = side * 0.455;
      const lz = shoulderTopZ(ly, lx) + 0.014;
      mb.addGeo(chamferBoxGeo([lx, ly, lz], [0.175, 0.028, 0.009], 0.003), 'grille_dark');
    }
  }

  // Hood pins near the front corners.
  for (const side of [-1, 1]) {
    const px = side * 0.555, py = 1.985;
    const pz = shoulderTopZ(py, px) + 0.010;
    mb.addGeo(cylinderGeo([px, py, pz - 0.004], [px, py, pz + 0.012], 0.020, 0.018, 10), 'chrome');
  }

  if (damaged) {
    // Hinge edge stays seated; the panel buckles upward toward the nose with a
    // twist toward the right front corner.
    for (const p of mb.verts) {
      const t = smoothstep(1.60, 2.10, p[1]);
      if (t <= 0) continue;
      const bias = 0.86 + 0.28 * smoothstep(-0.78, 0.78, p[0]);
      const lift = (0.003 + 0.017 * Math.pow(t, 1.8)) * bias + 0.005 * t * t * (p[0] / 0.78);
      p[2] += lift;
    }
    dentList(mb, [
      [[-0.28, 1.54, 0.90], 0.36, 0.024, [0, 0, -1], 2.2],
      [[0.44, 1.88, 0.88], 0.26, 0.014, [0, -0.2, -1], 2.4],
      [[-0.10, 2.04, 0.86], 0.22, 0.010, [0, -0.3, -1], 2.4],
    ]);
  }
  return makeObject('hood', mb, { origin: [0, yRear + 0.004, shoulderTopZ(yRear, 0) + 0.009] });
}

// ----------------------------------------------------------------- trunk ----
function buildTrunk(damaged) {
  const mb = new MeshBuilder();
  const yRear = TRUNK_Y_REAR, yFront = TRUNK_Y_FRONT;
  addDeckBacking(mb, yRear - 0.012, yFront + 0.012, (y) => trunkSpan(y) + 0.008);
  mb.addGeo(panelGeo(20, 26, (u, v) => {
    const y = lerp(yRear, yFront, v);
    const x = (2 * u - 1) * trunkSpan(y);
    return [x, y, shoulderTopZ(y, x) + 0.009];
  }, [0, 0, -0.015]), 'paint_primary');

  // Twin stripes aligned with the roof and hood bands.
  for (const cx of [-0.280, 0.280]) {
    mb.addGeo(panelGeo(3, 16, (u, v) => {
      const y = lerp(-2.062, -1.290, v);
      const x = cx + (u * 2 - 1) * 0.062;
      return [x, y, shoulderTopZ(y, x) + 0.013];
    }, [0, 0, -0.007]), 'paint_secondary');
  }

  // Rear-deck louver panel between the stripes, sunk nearly flush with the deck.
  mb.addGeo(panelGeo(4, 8, (u, v) => {
    const y = lerp(-1.470, -1.305, v);
    const x = (2 * u - 1) * 0.158;
    return [x, y, shoulderTopZ(y, x) + 0.010];
  }, [0, 0, -0.006]), 'grille_dark');
  for (const ly of [-1.447, -1.403, -1.359, -1.317]) {
    mb.addGeo(chamferBoxGeo([0, ly, shoulderTopZ(ly, 0) + 0.013], [0.285, 0.022, 0.007], 0.003), 'steel_dark');
  }

  if (damaged) {
    // Rear lip curls upward smoothly while the front edge stays flush, biased
    // toward the right rear corner.
    for (const p of mb.verts) {
      const t = 1 - smoothstep(-2.10, -1.78, p[1]);
      if (t <= 0) continue;
      const bias = 0.72 + 0.40 * smoothstep(-0.72, 0.72, p[0]);
      const lift = 0.028 * Math.pow(t, 1.45) * bias;
      p[2] += lift;
    }
    dentList(mb, [
      [[0.30, -1.72, 0.93], 0.34, 0.018, [0, 0, -1], 2.3],
      [[-0.46, -1.94, 0.92], 0.26, 0.012, [0.15, 0, -1], 2.3],
    ]);
  }
  return makeObject('trunk', mb, { origin: [0, yFront - 0.004, shoulderTopZ(yFront, 0) + 0.009] });
}

// ------------------------------------------------------------------ roof ----
function buildRoof(damaged) {
  const mb = new MeshBuilder();
  const roofX = 0.646;
  mb.addGeo(panelGeo(20, 16, (u, v) => {
    const x = (u * 2 - 1) * roofX;
    const y = lerp(ROOF_Y0 + 0.004, ROOF_Y1 - 0.004, v);
    return [x, y, roofSurface(x, y) + 0.002];
  }, [0, 0, -0.040]), 'paint_primary');

  for (const cx of [-0.280, 0.280]) {
    mb.addGeo(panelGeo(3, 14, (u, v) => {
      const x = cx + (u * 2 - 1) * 0.062;
      const y = lerp(ROOF_Y0 + 0.030, ROOF_Y1 - 0.024, v);
      return [x, y, roofSurface(x, y) + 0.008];
    }, [0, 0, -0.006]), 'paint_secondary');
  }

  if (damaged) {
    dentList(mb, [
      [[0.28, -0.20, 1.36], 0.42, 0.032, [0.08, 0, -1], 2.0],
      [[-0.34, 0.10, 1.35], 0.28, 0.020, [-0.05, 0.08, -1], 2.2],
    ]);
  }
  return makeObject('roof', mb, { origin: [0, -0.15, 1.30] });
}

// ---------------------------------------------------------------- export ----
export function buildParts(damaged = false) {
  const parts = {};
  parts.body_shell = buildBodyShell(damaged);
  parts.underbody = buildUnderbody();
  parts.engine = buildEngine();
  parts.hood = buildHood(damaged);
  parts.trunk = buildTrunk(damaged);
  parts.roof = buildRoof(damaged);
  parts.spoiler = buildSpoiler(damaged);
  for (const side of [-1, 1]) {
    const sfx = side < 0 ? 'l' : 'r';
    parts[side < 0 ? 'door_fl' : 'door_fr'] = buildDoor(side, damaged);
    parts[`fender_f${sfx}`] = buildFender(side, 'front', damaged);
    parts[`fender_r${sfx}`] = buildFender(side, 'rear', damaged);
    parts[side < 0 ? 'rocker_l' : 'rocker_r'] = buildRocker(side, damaged);
  }
  parts.interior = buildInterior();
  parts.cabin_frame = buildCabinFrame();
  Object.assign(parts, buildBumpers(damaged));
  parts.grille = buildGrille();
  Object.assign(parts, buildHeadlights());
  Object.assign(parts, buildTaillights());
  parts.exhaust = buildExhaust();
  Object.assign(parts, buildMirrors(damaged));
  Object.assign(parts, buildGlass(damaged));
  smoothByAngle(Object.values(parts), 38);
  return parts;
}
