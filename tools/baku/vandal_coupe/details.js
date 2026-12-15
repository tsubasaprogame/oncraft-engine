// Exterior details: bumpers, grille, lamps, mirrors and rear wing.
import {
  V, clamp, lerp, MeshBuilder, makeObject, chamferBoxGeo, cylinderGeo, beamGeo,
  loftRingsGeo, panelGeo, roundedRectProfile, eulerMat,
} from 'lib.js';
import { DIM, halfWidth, topSurfaceZ } from 'design.js';
import { pathSweep, pathYAtX, pushVerts, dentList, shoulderTopZ } from 'surfaces.js';

// Polygonal bumper cross-section: (u = outward, v = vertical).
function fasciaProfile(uIn, outTop, outMid, outBot, hv, ch) {
  return [
    [uIn, -hv + ch * 0.6],
    [outBot - ch, -hv],
    [outBot, -hv + ch],
    [outBot + (outMid - outBot) * 0.65, -hv * 0.36],
    [outMid, hv * 0.05],
    [outTop, hv * 0.58],
    [outTop - 0.004, hv - ch * 0.55],
    [outTop - ch, hv],
    [uIn + ch, hv],
    [uIn, hv - ch * 0.6],
  ];
}

const FRONT_PATH = [
  [-0.888, 1.76], [-0.902, 1.86], [-0.906, 1.96], [-0.898, 2.04], [-0.878, 2.11],
  [-0.846, 2.17], [-0.800, 2.218], [-0.740, 2.256], [-0.662, 2.286], [-0.560, 2.306],
  [-0.440, 2.320], [-0.240, 2.329], [0.0, 2.332], [0.240, 2.329], [0.440, 2.320],
  [0.560, 2.306], [0.662, 2.286], [0.740, 2.256], [0.800, 2.218], [0.846, 2.17],
  [0.878, 2.11], [0.898, 2.04], [0.906, 1.96], [0.902, 1.86], [0.888, 1.76],
];

const REAR_PATH = [
  [0.888, -1.76], [0.902, -1.86], [0.906, -1.96], [0.898, -2.04], [0.878, -2.11],
  [0.846, -2.17], [0.800, -2.218], [0.740, -2.256], [0.662, -2.286], [0.560, -2.306],
  [0.440, -2.320], [0.240, -2.329], [0.0, -2.332], [-0.240, -2.329], [-0.440, -2.320],
  [-0.560, -2.306], [-0.662, -2.286], [-0.740, -2.256], [-0.800, -2.218], [-0.846, -2.17],
  [-0.878, -2.11], [-0.898, -2.04], [-0.906, -1.96], [-0.902, -1.86], [-0.888, -1.76],
];

function slicePath(path, maxAbsX) {
  const idx = [];
  for (let i = 0; i < path.length; i++) if (Math.abs(path[i][0]) <= maxAbsX) idx.push(i);
  const a = idx[0], b = idx[idx.length - 1];
  return path.slice(a, b + 1);
}

export function buildBumpers(damaged) {
  const out = {};

  // ---------------------------------------------------------- front --------
  {
    const mb = new MeshBuilder();
    mb.addGeo(pathSweep(FRONT_PATH, 0.405, fasciaProfile(-0.105, 0.026, 0.031, 0.020, 0.100, 0.022)), 'paint_primary');
    // Dark lower splitter / chin wrapping the whole nose.
    mb.addGeo(pathSweep(FRONT_PATH, 0.286, fasciaProfile(-0.09, 0.016, 0.020, 0.011, 0.024, 0.009)), 'steel_dark');
    // Central dark air intake with two slats.
    const intakePath = slicePath(FRONT_PATH, 0.45);
    mb.addGeo(pathSweep(intakePath, 0.358, fasciaProfile(-0.018, 0.034, 0.036, 0.030, 0.048, 0.014)), 'grille_dark');
    for (const dz of [-0.016, 0.016]) {
      mb.addGeo(pathSweep(intakePath, 0.358 + dz, fasciaProfile(-0.006, 0.037, 0.039, 0.035, 0.007, 0.0025)), 'steel_dark');
    }
    // Round fog lamps in the bumper corners.
    for (const side of [-1, 1]) {
      const fx = side * 0.650;
      const fy = pathYAtX(FRONT_PATH, fx) + 0.020;
      const fz = 0.402;
      mb.addGeo(cylinderGeo([fx, fy - 0.010, fz], [fx, fy + 0.020, fz], 0.050, 0.046, 18), 'chrome');
      mb.addGeo(cylinderGeo([fx, fy + 0.016, fz], [fx, fy + 0.028, fz], 0.038, 0.034, 18), 'light_front');
    }
    if (damaged) {
      dentList(mb, [
        [[0.62, 2.31, 0.46], 0.36, 0.052, [-0.25, -1, -0.15], 1.9],
        [[-0.74, 2.16, 0.38], 0.28, 0.032, [0.5, 0.75, -0.15], 2.0],
        [[-0.28, 2.34, 0.40], 0.20, 0.018, [0, -1, -0.1], 2.2],
      ]);
    }
    const ob = makeObject('bumper_front', mb, { origin: [-0.52, 2.12, 0.42] });
    if (damaged) {
      ob.rotation_euler = [0.018, 0.050, 0.022];
    }
    out.bumper_front = ob;
  }

  // ----------------------------------------------------------- rear --------
  {
    const mb = new MeshBuilder();
    mb.addGeo(pathSweep(REAR_PATH, 0.408, fasciaProfile(-0.105, 0.026, 0.031, 0.020, 0.098, 0.022)), 'paint_primary');
    mb.addGeo(pathSweep(REAR_PATH, 0.282, fasciaProfile(-0.09, 0.013, 0.018, 0.009, 0.026, 0.009)), 'steel_dark');
    // Dark diffuser block across the centre under the bumper.
    mb.addGeo(chamferBoxGeo([0, -2.205, 0.264], [1.14, 0.30, 0.036], 0.010, eulerMat(-0.05, 0, 0)), 'grille_dark');
    for (const fx of [-0.34, -0.17, 0.17, 0.34]) {
      mb.addGeo(chamferBoxGeo([fx, -2.30, 0.258], [0.020, 0.16, 0.052], 0.006, eulerMat(-0.05, 0, 0)), 'steel_dark');
    }
    // Chrome plate surround, recess and licence plate on the bumper centre.
    mb.addGeo(chamferBoxGeo([0, -2.343, 0.408], [0.47, 0.020, 0.112], 0.010), 'chrome');
    mb.addGeo(chamferBoxGeo([0, -2.353, 0.408], [0.438, 0.016, 0.088], 0.007), 'grille_dark');
    mb.addGeo(chamferBoxGeo([0, -2.363, 0.408], [0.396, 0.008, 0.068], 0.004), 'paint_secondary');
    // Small red corner reflectors.
    for (const side of [-1, 1]) {
      const rx = side * 0.720;
      const ry = pathYAtX(REAR_PATH, rx) - 0.024;
      mb.addGeo(chamferBoxGeo([rx, ry, 0.408], [0.130, 0.014, 0.030], 0.006), 'light_rear');
    }
    if (damaged) {
      dentList(mb, [
        [[-0.64, -2.30, 0.46], 0.36, 0.050, [0.22, 1, -0.10], 1.9],
        [[0.72, -2.15, 0.39], 0.26, 0.030, [-0.5, -0.75, -0.15], 2.0],
        [[0.22, -2.35, 0.40], 0.18, 0.018, [0, 1, 0], 2.2],
      ]);
    }
    const ob = makeObject('bumper_rear', mb, { origin: [0.50, -2.12, 0.42] });
    if (damaged) {
      ob.rotation_euler = [0.014, -0.040, 0.020];
    }
    out.bumper_rear = ob;
  }
  return out;
}

export function buildGrille() {
  const mb = new MeshBuilder();
  mb.addGeo(chamferBoxGeo([0, 2.314, 0.610], [0.63, 0.050, 0.158], 0.014), 'chrome');
  mb.addGeo(chamferBoxGeo([0, 2.330, 0.610], [0.555, 0.055, 0.122], 0.010), 'grille_dark');
  for (const dz of [-0.044, -0.022, 0.0, 0.022, 0.044]) {
    mb.addGeo(chamferBoxGeo([0, 2.361, 0.610 + dz], [0.505, 0.012, 0.009], 0.003), 'chrome');
  }
  // Vertical centre divider and small diamond badge.
  mb.addGeo(chamferBoxGeo([0, 2.362, 0.610], [0.012, 0.012, 0.108], 0.003), 'chrome');
  mb.addGeo(chamferBoxGeo([0, 2.369, 0.610], [0.062, 0.010, 0.062], 0.008, eulerMat(0, Math.PI / 4, 0)), 'paint_secondary');
  return makeObject('grille', mb, { origin: [0, 2.34, 0.61] });
}

export function buildHeadlights() {
  const out = {};
  for (const side of [-1, 1]) {
    const name = side < 0 ? 'headlight_l' : 'headlight_r';
    const mb = new MeshBuilder();
    // Dark recessed housing covering both round lamps.
    mb.addGeo(chamferBoxGeo([side * 0.495, 2.322, 0.634], [0.405, 0.040, 0.136], 0.014), 'grille_dark');
    for (const [lx, rr] of [[0.405, 0.066], [0.596, 0.064]]) {
      const x = side * lx;
      // Chrome bucket, thin dark inner rim, smoked flat lens and a small
      // off-centre projector bulb tucked just behind the lens plane.
      mb.addGeo(cylinderGeo([x, 2.322, 0.638], [x, 2.354, 0.638], rr, rr - 0.005, 22), 'chrome');
      mb.addGeo(cylinderGeo([x, 2.352, 0.638], [x, 2.360, 0.638], rr - 0.006, rr - 0.010, 22), 'steel_dark');
      mb.addGeo(cylinderGeo([x, 2.355, 0.638], [x, 2.363, 0.638], rr - 0.011, rr - 0.016, 22), 'lamp_lens');
      mb.addGeo(cylinderGeo([x, 2.360, 0.626], [x, 2.366, 0.626], 0.019, 0.016, 14), 'light_front');
    }
    // Amber indicator strip at the bottom of the housing.
    mb.addGeo(chamferBoxGeo([side * 0.497, 2.348, 0.578], [0.115, 0.018, 0.020], 0.006), 'light_amber');
    out[name] = makeObject(name, mb, { origin: [side * 0.50, 2.34, 0.63] });
  }
  return out;
}

export function buildTaillights() {
  const out = {};
  for (const side of [-1, 1]) {
    const name = side < 0 ? 'taillight_l' : 'taillight_r';
    const mb = new MeshBuilder();
    mb.addGeo(chamferBoxGeo([side * 0.455, -2.316, 0.678], [0.490, 0.028, 0.152], 0.014), 'chrome');
    mb.addGeo(chamferBoxGeo([side * 0.455, -2.326, 0.678], [0.464, 0.026, 0.128], 0.008), 'grille_dark');
    // Inner red, amber indicator, outer red; small white reverse lamp below.
    mb.addGeo(chamferBoxGeo([side * 0.305, -2.341, 0.684], [0.146, 0.014, 0.094], 0.008), 'light_rear');
    mb.addGeo(chamferBoxGeo([side * 0.440, -2.341, 0.684], [0.082, 0.014, 0.076], 0.007), 'light_amber');
    mb.addGeo(chamferBoxGeo([side * 0.576, -2.341, 0.684], [0.146, 0.014, 0.094], 0.008), 'light_rear');
    mb.addGeo(chamferBoxGeo([side * 0.440, -2.338, 0.630], [0.082, 0.012, 0.024], 0.005), 'light_front');
    out[name] = makeObject(name, mb, { origin: [side * 0.455, -2.34, 0.678] });
  }
  return out;
}

export function buildMirrors(damaged = false) {
  const out = {};
  for (const side of [-1, 1]) {
    const name = side < 0 ? 'mirror_l' : 'mirror_r';
    const mb = new MeshBuilder();
    // Short stalk from the A-pillar base / door corner.
    mb.addGeo(beamGeo([side * 0.846, 0.768, 0.888], [side * 0.888, 0.756, 0.912], 0.024, 0.018, 0.006), 'steel_dark');
    // Compact teardrop housing.
    const podPts = [
      [0.000, 0.050], [0.024, 0.036], [0.030, 0.000], [0.022, -0.042], [0.000, -0.056],
      [-0.002, -0.056], [-0.032, -0.040], [-0.040, 0.002], [-0.030, 0.036],
    ];
    const pod = (x, s, hz) => podPts.map(([py, pz]) => [x, 0.742 + py, 0.922 + pz * hz]);
    const hx = side * 0.914;
    mb.addGeo(loftRingsGeo([
      pod(hx - side * 0.038, 0.72, 0.78),
      pod(hx - side * 0.012, 0.98, 0.98),
      pod(hx + side * 0.016, 0.94, 0.94),
      pod(hx + side * 0.032, 0.66, 0.70),
    ], true, true), 'paint_primary');
    // Rear-facing mirror glass on the -Y face.
    mb.addGeo(chamferBoxGeo([side * 0.914, 0.692, 0.924], [0.060, 0.010, 0.046], 0.004), 'glass_dark');
    const origin = [side * 0.850, 0.764, 0.890];
    const ob = makeObject(name, mb, { origin });
    if (damaged && side < 0) {
      ob.rotation_euler = [0.04, -0.20, 0.14];
    }
    out[name] = ob;
  }
  return out;
}

export function buildSpoiler(damaged = false) {
  const mb = new MeshBuilder();
  const chord = 0.230;
  // Airfoil section in local (y, z): segment 0 is the leading (+Y) edge.
  const airfoil = [
    [0.115, 0.002], [0.084, 0.014], [0.036, 0.021], [-0.020, 0.021],
    [-0.072, 0.015], [-0.108, 0.006], [-0.115, 0.001],
    [-0.108, -0.006], [-0.070, -0.013], [-0.018, -0.018], [0.040, -0.017],
    [0.090, -0.010],
  ];
  const wingAngle = -0.14;
  const ca = Math.cos(wingAngle), sa = Math.sin(wingAngle);
  const wingY = -2.076, wingZ = 0.948;
  const wingZAt = (x) => wingZ + 0.008 * (1 - Math.pow(clamp(Math.abs(x) / 0.76, 0, 1), 2));
  const ringAtX = (x) => airfoil.map(([ly, lz]) => [
    x,
    wingY + ly * ca - lz * sa,
    wingZAt(x) + ly * sa + lz * ca,
  ]);
  const spans = [
    [-0.758, -0.330, 'paint_primary'],
    [-0.330, -0.212, 'paint_secondary'],
    [-0.212, 0.212, 'paint_primary'],
    [0.212, 0.330, 'paint_secondary'],
    [0.330, 0.758, 'paint_primary'],
  ];
  for (const [x0, x1, mat] of spans) {
    mb.addGeo(loftRingsGeo([ringAtX(x0), ringAtX(x1)], true, true), mat);
  }
  // Slim end plates and swept body-colour pylons seated into the deck.
  for (const side of [-1, 1]) {
    mb.addGeo(chamferBoxGeo([side * 0.770, wingY, wingZ + 0.004], [0.016, 0.214, 0.074], 0.008, eulerMat(-0.07, 0, 0)), 'paint_primary');
    const deckZ = shoulderTopZ(-2.086, 0.44) + 0.004;
    const pylon = (yc, hy, hx, z, ch) => roundedRectProfile(-hx, hx, -hy, hy, ch).map(([pu, pv]) => [side * 0.44 + pu, yc + pv, z]);
    mb.addGeo(loftRingsGeo([
      pylon(wingY + 0.056, 0.082, 0.036, deckZ - 0.008, 0.012),
      pylon(wingY + 0.040, 0.066, 0.030, deckZ + 0.020, 0.012),
      pylon(wingY + 0.018, 0.050, 0.024, wingZ - 0.008, 0.010),
    ], true, true), 'paint_primary');
  }
  if (damaged) {
    dentList(mb, [
      [[-0.56, wingY - 0.02, wingZ + 0.02], 0.42, 0.022, [0.15, 0, -1], 1.8],
      [[0.34, wingY + 0.04, wingZ + 0.01], 0.26, 0.012, [0, 0.4, -1], 2.0],
    ]);
    // Slight bend across the wing toward the damaged left side.
    for (const p of mb.verts) {
      const t = clamp((-p[0] - 0.10) / 0.66, 0, 1);
      p[2] -= 0.018 * t * t;
    }
  }
  return makeObject('spoiler', mb, { origin: [0, wingY, wingZ] });
}
