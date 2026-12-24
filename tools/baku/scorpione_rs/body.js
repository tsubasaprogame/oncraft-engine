// Scorpione RS body shell (the master part) and the deck panels that bolt to
// it: front hood, louvered engine cover, roof and rear glass louvers.
import {
  V, clamp, lerp, smoothstep, MeshBuilder, makeObject, loftRingsGeo, panelGeo,
  chamferBoxGeo, cylinderGeo, beamGeo, smoothByAngle,
} from 'lib.js';
import { DIM, halfWidth, halfSection, topSurfaceZ } from 'design.js';
import {
  Z_BASE, SHELL_Y, shoulderTopZ, pushVerts, dentList,
  roofSurface, ROOF_X, ROOF_Y0, ROOF_Y1, wsPoint, WS_N, WS_Y0,
  rgPoint, RG_N, RG_Y0, curvedBeamGeo,
} from 'surfaces.js';
import { MOUNTS } from 'mounts.js';
import { buildEngine, buildUnderbody, buildExhaust } from 'mechanical.js';
import { buildFender, buildDoor, buildRocker } from 'panels.js';
import { buildCabinFrame, buildGlass } from 'cabin.js';
import {
  buildBumpers, buildGrille, buildHeadlights, buildTaillights, buildMirrors, buildSpoiler,
} from 'details.js';
import { buildInterior } from 'interior.js';

// ------------------------------------------------------------ body shell ----
const RECESS_X = 0.660;
const RING_N = 30;

function cornerTaper(v, d = 0.06) {
  return smoothstep(0, d, v) * smoothstep(0, d, 1 - v);
}

function hoodSpan(y, v) {
  return 0.800 * halfWidth(y) * (0.94 + 0.06 * cornerTaper(v));
}

function buildShellRing(y) {
  const { pts, W, zT } = halfSection(y);
  const ring = [];
  for (let i = 0; i <= 10; i++) ring.push([pts[i][0], y, pts[i][1]]);
  ring.push([pts[11][0], y, pts[11][1]]);                 // 11 fender crest
  ring.push([pts[12][0], y, pts[12][1]]);                 // 12
  ring.push([0.46 * W, y, shoulderTopZ(y, 0.46 * W)]);    // 13
  ring.push([0.22 * W, y, shoulderTopZ(y, 0.22 * W)]);    // 14
  ring.push([0, y, pts[13][1]]);                          // 15
  ring.push([-0.22 * W, y, shoulderTopZ(y, 0.22 * W)]);   // 16
  ring.push([-0.46 * W, y, shoulderTopZ(y, 0.46 * W)]);   // 17
  ring.push([-pts[12][0], y, pts[12][1]]);                // 18
  ring.push([-pts[11][0], y, pts[11][1]]);                // 19
  for (let i = 10; i >= 1; i--) ring.push([-pts[i][0], y, pts[i][1]]); // 20..29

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
  // Recessed dark bays under the separate hood and louvered engine cover so
  // the mechanical parts are revealed when those panels are swapped or hidden.
  // The rim follows the fender crests (ring 11/19); vertices 12..18 drop to a
  // flat tray above the floor pan, deep enough to clear the cooling pack and
  // the mid-rear engine.
  const BAY_Z = 0.300;
  const hoodBay = smoothstep(0.700, 0.745, y) * (1 - smoothstep(1.825, 1.865, y));
  const engBay = smoothstep(-1.860, -1.815, y) * (1 - smoothstep(-1.385, -1.340, y));
  const bay = Math.max(hoodBay, engBay);
  if (bay > 0.001) {
    for (let i = 12; i <= 18; i++) {
      ring[i] = [ring[i][0], y, lerp(ring[i][2], BAY_Z, bay)];
    }
  }
  return { ring, flags, bay };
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
    if (j >= 11 && j <= 18 && Math.max(a.bay, b.bay) > 0.35) return 'grille_dark';
    if ((j === 3 || j === 4 || j === 25 || j === 26) && avg < 0.08) return 'paint_secondary';
    return null;
  };
  mb.addGeo(loftRingsGeo(rings, true, true, faceMat), 'paint_primary');

  // Floor pan under the cabin.
  mb.addGeo(chamferBoxGeo([0, -0.02, 0.226], [1.42, 3.78, 0.036], 0.010), 'steel_dark');

  // Cowl panel between hood and windshield.
  mb.addGeo(panelGeo(14, 3, (u, v) => {
    const y = lerp(WS_Y0 - 0.020, 0.674, v);
    const x = (2 * u - 1) * 0.80 * halfWidth(y);
    return [x, y, shoulderTopZ(y, x) + 0.006];
  }, [0, 0, -0.014]), 'grille_dark');

  // Two wipers parked along the windshield base.
  const wiper = (u0, v0, u1, v1) => {
    const a = wsPoint(u0, v0), b = wsPoint(u1, v1);
    const p0 = V.add(a, V.mul(WS_N, 0.009));
    const p1 = V.add(b, V.mul(WS_N, 0.009));
    mb.addGeo(beamGeo(p0, p1, 0.020, 0.009, 0.003), 'grille_dark');
  };
  wiper(0.16, 0.030, 0.47, 0.100);
  wiper(0.84, 0.030, 0.53, 0.100);

  // Rear glass base rubber seal, seated over the front edge of the engine cover.
  mb.addGeo(panelGeo(16, 3, (u, v) => {
    const y = lerp(RG_Y0 - 0.026, RG_Y0 + 0.006, v);
    const x = (2 * u - 1) * 0.600;
    return [x, y, shoulderTopZ(y, x) + 0.012];
  }, [0, 0, -0.014]), 'grille_dark');

  if (damaged) {
    dentList(mb, [
      [[-0.52, DIM.tailY + 0.025, 0.700], 0.34, 0.022, [0, 1, -0.05], 2.0],
      [[0.46, DIM.noseY - 0.025, 0.560], 0.26, 0.015, [-0.1, -1, -0.25], 2.0],
    ]);
  }
  return makeObject('body_shell', mb, { origin: [0, 0, 0] });
}

// ------------------------------------------------------- deck panels ---------
// Dark backing slightly larger than a top panel; moves with the panel and
// leaves a crisp dark shut line around its edge when closed.
function addDeckBacking(mb, y0, y1, spanFn) {
  mb.addGeo(panelGeo(40, 24, (u, v) => {
    const y = lerp(y0, y1, v);
    const x = (2 * u - 1) * spanFn(y, v) * 1.016;
    return [x, y, shoulderTopZ(y, x) + 0.0055];
  }, [0, 0, -0.012]), 'grille_dark');
}

// ------------------------------------------------------------------ hood ----
function buildHood(damaged) {
  const mb = new MeshBuilder();
  const yRear = 0.672, yFront = 1.895;
  addDeckBacking(mb, yRear - 0.012, yFront + 0.012, (y, v) => hoodSpan(y, v) + 0.008);
  mb.addGeo(panelGeo(18, 28, (u, v) => {
    const y = lerp(yRear, yFront, v);
    const x = (2 * u - 1) * hoodSpan(y, v);
    return [x, y, shoulderTopZ(y, x) + 0.009];
  }, [0, 0, -0.015]), 'paint_primary');

  // Twin centre stripes aligned with roof and engine cover.
  for (const cx of [-0.155, 0.155]) {
    mb.addGeo(panelGeo(3, 20, (u, v) => {
      const y = lerp(yRear + 0.020, yFront - 0.035, v);
      const x = cx + (u * 2 - 1) * 0.052;
      return [x, y, shoulderTopZ(y, x) + 0.013];
    }, [0, 0, -0.007]), 'paint_secondary');
  }

  // Two pairs of slim extraction vents near the cowl.
  for (const side of [-1, 1]) {
    for (const ly of [0.960, 1.020]) {
      const lx = side * 0.465;
      mb.addGeo(
        chamferBoxGeo([lx, ly, shoulderTopZ(ly, lx) + 0.013], [0.175, 0.030, 0.008], 0.003),
        'grille_dark',
      );
    }
  }
  // Hood pins near the front corners.
  for (const side of [-1, 1]) {
    const px = side * 0.470, py = 1.800;
    const pz = shoulderTopZ(py, px) + 0.010;
    mb.addGeo(cylinderGeo([px, py, pz - 0.004], [px, py, pz + 0.012], 0.019, 0.017, 10), 'chrome');
  }

  if (damaged) {
    for (const p of mb.verts) {
      const t = smoothstep(1.42, 1.90, p[1]);
      if (t <= 0) continue;
      const bias = 0.86 + 0.28 * smoothstep(-0.72, 0.72, p[0]);
      const lift = (0.003 + 0.016 * Math.pow(t, 1.8)) * bias + 0.005 * t * t * (p[0] / 0.72);
      p[2] += lift;
    }
    dentList(mb, [
      [[-0.26, 1.38, 0.80], 0.34, 0.024, [0, 0, -1], 2.2],
      [[0.42, 1.70, 0.74], 0.26, 0.014, [0, -0.2, -1], 2.4],
      [[-0.10, 1.84, 0.66], 0.22, 0.010, [0, -0.3, -1], 2.4],
    ]);
  }
  return makeObject('hood', mb, { origin: MOUNTS.hood.pivot });
}

// ----------------------------------------------------------- engine cover ----
function buildEngineCover(damaged) {
  const mb = new MeshBuilder();
  const yRear = -1.878, yFront = -1.328;
  const span = (y, v) => 0.800 * halfWidth(y) * (0.93 + 0.07 * cornerTaper(v));
  addDeckBacking(mb, yRear - 0.012, yFront + 0.012, (y, v) => span(y, v) + 0.008);
  mb.addGeo(panelGeo(20, 26, (u, v) => {
    const y = lerp(yRear, yFront, v);
    const x = (2 * u - 1) * span(y, v);
    return [x, y, shoulderTopZ(y, x) + 0.009];
  }, [0, 0, -0.015]), 'paint_primary');

  // Twin stripes aligned with hood and roof.
  for (const cx of [-0.155, 0.155]) {
    mb.addGeo(panelGeo(3, 18, (u, v) => {
      const y = lerp(yRear + 0.035, yFront - 0.020, v);
      const x = cx + (u * 2 - 1) * 0.052;
      return [x, y, shoulderTopZ(y, x) + 0.013];
    }, [0, 0, -0.007]), 'paint_secondary');
  }

  // Dark louver insert with eight raised slats over the mid-rear engine.
  mb.addGeo(panelGeo(12, 14, (u, v) => {
    const y = lerp(-1.778, -1.462, v);
    const x = (2 * u - 1) * 0.425;
    return [x, y, shoulderTopZ(y, x) + 0.013];
  }, [0, 0, -0.007]), 'grille_dark');
  for (let k = 0; k < 8; k++) {
    const y = lerp(-1.748, -1.492, k / 7);
    const pts = [];
    for (let i = 0; i <= 8; i++) {
      const x = lerp(-0.405, 0.405, i / 8);
      pts.push([x, y, shoulderTopZ(y, x) + 0.018]);
    }
    mb.addGeo(curvedBeamGeo(pts, 0.030, 0.010, 0.0035), 'steel_dark');
  }
  // Lid pins at the front corners by the rear glass seal.
  for (const side of [-1, 1]) {
    const px = side * 0.505, py = -1.840;
    const pz = shoulderTopZ(py, px) + 0.010;
    mb.addGeo(cylinderGeo([px, py, pz - 0.004], [px, py, pz + 0.012], 0.018, 0.016, 10), 'chrome');
  }

  if (damaged) {
    for (const p of mb.verts) {
      const t = 1 - smoothstep(-1.88, -1.60, p[1]);
      if (t <= 0) continue;
      const bias = 0.74 + 0.38 * smoothstep(-0.68, 0.68, p[0]);
      p[2] += 0.026 * Math.pow(t, 1.5) * bias;
    }
    dentList(mb, [
      [[0.28, -1.58, 0.93], 0.32, 0.018, [0, 0, -1], 2.3],
      [[-0.44, -1.76, 0.91], 0.26, 0.012, [0.15, 0, -1], 2.3],
    ]);
  }
  return makeObject('engine_cover', mb, { origin: MOUNTS.engine_cover.pivot });
}

// ------------------------------------------------------------------ roof ----
function buildRoof(damaged) {
  const mb = new MeshBuilder();
  const roofX = ROOF_X - 0.002;
  mb.addGeo(panelGeo(20, 16, (u, v) => {
    const x = (u * 2 - 1) * roofX;
    const y = lerp(ROOF_Y0 + 0.004, ROOF_Y1 - 0.004, v);
    return [x, y, roofSurface(x, y) + 0.002];
  }, [0, 0, -0.038]), 'paint_primary');

  for (const cx of [-0.155, 0.155]) {
    mb.addGeo(panelGeo(3, 14, (u, v) => {
      const x = cx + (u * 2 - 1) * 0.052;
      const y = lerp(ROOF_Y0 + 0.028, ROOF_Y1 - 0.022, v);
      return [x, y, roofSurface(x, y) + 0.008];
    }, [0, 0, -0.006]), 'paint_secondary');
  }

  if (damaged) {
    dentList(mb, [
      [[0.26, -0.32, 1.14], 0.40, 0.030, [0.08, 0, -1], 2.0],
      [[-0.32, -0.12, 1.13], 0.26, 0.018, [-0.05, 0.08, -1], 2.2],
    ]);
  }
  return makeObject('roof', mb, { origin: MOUNTS.roof.pivot });
}

// ---------------------------------------------------------- rear louvers ----
function buildRearLouvers(damaged) {
  const mb = new MeshBuilder();
  const lift = RG_N;

  for (const v of [0.16, 0.30, 0.44, 0.58, 0.72, 0.86]) {
    const pts = [];
    for (let i = 0; i <= 10; i++) {
      const u = lerp(0.035, 0.965, i / 10);
      const p = rgPoint(u, v);
      pts.push([p[0], p[1] + lift[1] * 0.017, p[2] + lift[2] * 0.017]);
    }
    mb.addGeo(curvedBeamGeo(pts, 0.088, 0.014, 0.004), 'grille_dark');
  }
  // Slim side rails framing the slats along the glass edges.
  for (const side of [-1, 1]) {
    const u = side < 0 ? 0.035 : 0.965;
    const pts = [];
    for (let i = 0; i <= 10; i++) {
      const v = lerp(0.12, 0.90, i / 10);
      const p = rgPoint(u, v);
      pts.push([p[0], p[1] + lift[1] * 0.018, p[2] + lift[2] * 0.018]);
    }
    mb.addGeo(curvedBeamGeo(pts, 0.026, 0.018, 0.005), 'grille_dark');
  }

  if (damaged) {
    for (const p of mb.verts) {
      const t = clamp((-p[0] - 0.10) / 0.45, 0, 1);
      p[2] -= 0.012 * t * t;
      p[1] += 0.008 * t * t;
    }
  }
  return makeObject('rear_louvers', mb, { origin: MOUNTS.rear_louvers.pivot });
}

// ---------------------------------------------------------------- export ----
export function buildParts(damaged = false) {
  const parts = {};
  parts.body_shell = buildBodyShell(damaged);
  parts.underbody = buildUnderbody();
  parts.engine = buildEngine();
  parts.hood = buildHood(damaged);
  parts.engine_cover = buildEngineCover(damaged);
  parts.rear_louvers = buildRearLouvers(damaged);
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
