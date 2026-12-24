// Exterior details for the Scorpione RS: bumpers, grille, round recessed
// headlights, taillights, mirrors and rear wing.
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
  [-0.872, 1.680], [-0.862, 1.760], [-0.834, 1.840], [-0.802, 1.910], [-0.770, 1.970],
  [-0.725, 2.010], [-0.665, 2.042], [-0.590, 2.064], [-0.500, 2.078], [-0.390, 2.086],
  [-0.270, 2.090], [-0.140, 2.092], [0.0, 2.093],
  [0.140, 2.092], [0.270, 2.090], [0.390, 2.086], [0.500, 2.078], [0.590, 2.064],
  [0.665, 2.042], [0.725, 2.010], [0.770, 1.970], [0.802, 1.910], [0.834, 1.840],
  [0.862, 1.760], [0.872, 1.680],
];

const REAR_PATH = [
  [0.836, -1.690], [0.840, -1.780], [0.834, -1.860], [0.800, -1.930], [0.748, -1.982],
  [0.675, -2.012], [0.590, -2.032], [0.495, -2.046], [0.390, -2.054], [0.275, -2.058],
  [0.140, -2.060], [0.0, -2.061],
  [-0.140, -2.060], [-0.275, -2.058], [-0.390, -2.054], [-0.495, -2.046], [-0.590, -2.032],
  [-0.675, -2.012], [-0.748, -1.982], [-0.800, -1.930], [-0.834, -1.860], [-0.840, -1.780],
  [-0.836, -1.690],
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
    mb.addGeo(pathSweep(FRONT_PATH, 0.372, fasciaProfile(-0.080, 0.022, 0.026, 0.016, 0.082, 0.018)), 'paint_primary');
    // Dark lower splitter / chin wrapping the whole nose.
    mb.addGeo(pathSweep(FRONT_PATH, 0.278, fasciaProfile(-0.075, 0.014, 0.017, 0.009, 0.022, 0.008)), 'steel_dark');
    // Central dark air intake with two slats.
    const intakePath = slicePath(FRONT_PATH, 0.42);
    mb.addGeo(pathSweep(intakePath, 0.338, fasciaProfile(-0.014, 0.030, 0.032, 0.026, 0.036, 0.012)), 'grille_dark');
    for (const dz of [-0.013, 0.013]) {
      mb.addGeo(pathSweep(intakePath, 0.338 + dz, fasciaProfile(-0.006, 0.033, 0.035, 0.031, 0.006, 0.0022)), 'steel_dark');
    }
    // Small round fog lamps in the bumper corners.
    for (const side of [-1, 1]) {
      const fx = side * 0.625;
      const fy = pathYAtX(FRONT_PATH, fx) + 0.012;
      const fz = 0.365;
      mb.addGeo(cylinderGeo([fx, fy - 0.010, fz], [fx, fy + 0.016, fz], 0.042, 0.038, 18), 'chrome');
      mb.addGeo(cylinderGeo([fx, fy + 0.012, fz], [fx, fy + 0.022, fz], 0.032, 0.028, 18), 'light_front');
    }
    if (damaged) {
      dentList(mb, [
        [[0.58, 2.075, 0.42], 0.34, 0.048, [-0.25, -1, -0.15], 1.9],
        [[-0.70, 1.94, 0.36], 0.26, 0.030, [0.5, 0.75, -0.15], 2.0],
        [[-0.26, 2.10, 0.37], 0.20, 0.016, [0, -1, -0.1], 2.2],
      ]);
    }
    const ob = makeObject('bumper_front', mb, { origin: [-0.50, 1.96, 0.38] });
    if (damaged) {
      ob.rotation_euler = [0.018, 0.050, 0.022];
    }
    out.bumper_front = ob;
  }

  // ----------------------------------------------------------- rear --------
  {
    const mb = new MeshBuilder();
    mb.addGeo(pathSweep(REAR_PATH, 0.366, fasciaProfile(-0.080, 0.022, 0.026, 0.016, 0.080, 0.018)), 'paint_primary');
    mb.addGeo(pathSweep(REAR_PATH, 0.276, fasciaProfile(-0.072, 0.012, 0.016, 0.008, 0.022, 0.008)), 'steel_dark');
    // Dark diffuser block across the centre under the bumper.
    mb.addGeo(chamferBoxGeo([0, -1.992, 0.262], [1.04, 0.26, 0.034], 0.010, eulerMat(-0.05, 0, 0)), 'grille_dark');
    for (const fx of [-0.32, -0.16, 0.16, 0.32]) {
      mb.addGeo(chamferBoxGeo([fx, -2.065, 0.256], [0.020, 0.14, 0.050], 0.006, eulerMat(-0.05, 0, 0)), 'steel_dark');
    }
    // Chrome plate surround, recess and licence plate on the bumper centre.
    mb.addGeo(chamferBoxGeo([0, -2.092, 0.372], [0.44, 0.020, 0.104], 0.010), 'chrome');
    mb.addGeo(chamferBoxGeo([0, -2.102, 0.372], [0.408, 0.016, 0.080], 0.007), 'grille_dark');
    mb.addGeo(chamferBoxGeo([0, -2.110, 0.372], [0.368, 0.008, 0.062], 0.004), 'paint_secondary');
    // Small red corner reflectors.
    for (const side of [-1, 1]) {
      const rx = side * 0.675;
      const ry = pathYAtX(REAR_PATH, rx) - 0.022;
      mb.addGeo(chamferBoxGeo([rx, ry, 0.366], [0.120, 0.014, 0.028], 0.006), 'light_rear');
    }
    if (damaged) {
      dentList(mb, [
        [[-0.58, -2.07, 0.42], 0.34, 0.046, [0.22, 1, -0.10], 1.9],
        [[0.68, -1.94, 0.36], 0.24, 0.028, [-0.5, -0.75, -0.15], 2.0],
        [[0.20, -2.11, 0.37], 0.18, 0.016, [0, 1, 0], 2.2],
      ]);
    }
    const ob = makeObject('bumper_rear', mb, { origin: [0.48, -1.96, 0.38] });
    if (damaged) {
      ob.rotation_euler = [0.014, -0.040, 0.020];
    }
    out.bumper_rear = ob;
  }
  return out;
}

export function buildGrille() {
  const mb = new MeshBuilder();
  // Slim nose slot between the headlight pods with a fine horizontal bar.
  mb.addGeo(chamferBoxGeo([0, 2.045, 0.415], [0.46, 0.034, 0.058], 0.012), 'chrome');
  mb.addGeo(chamferBoxGeo([0, 2.058, 0.415], [0.415, 0.030, 0.040], 0.008), 'grille_dark');
  for (const dz of [-0.010, 0.010]) {
    mb.addGeo(chamferBoxGeo([0, 2.072, 0.415 + dz], [0.385, 0.008, 0.005], 0.002), 'chrome');
  }
  // Small diamond badge centred on the slot.
  mb.addGeo(chamferBoxGeo([0, 2.074, 0.415], [0.052, 0.010, 0.052], 0.007, eulerMat(0, Math.PI / 4, 0)), 'paint_secondary');
  return makeObject('grille', mb, { origin: [0, 2.06, 0.415] });
}

export function buildHeadlights() {
  const out = {};
  for (const side of [-1, 1]) {
    const name = side < 0 ? 'headlight_l' : 'headlight_r';
    const mb = new MeshBuilder();
    // Dark recessed housing covering two round lamps per side.
    mb.addGeo(chamferBoxGeo([side * 0.425, 2.046, 0.430], [0.330, 0.028, 0.096], 0.012), 'grille_dark');
    for (const [lx, rr, lz] of [[0.360, 0.041, 0.434], [0.510, 0.038, 0.432]]) {
      const x = side * lx;
      // Chrome bucket, thin dark inner rim, smoked flat lens and a small
      // off-centre projector bulb tucked just behind the lens plane.
      mb.addGeo(cylinderGeo([x, 2.046, lz], [x, 2.068, lz], rr, rr - 0.004, 20), 'chrome');
      mb.addGeo(cylinderGeo([x, 2.066, lz], [x, 2.073, lz], rr - 0.005, rr - 0.009, 20), 'steel_dark');
      mb.addGeo(cylinderGeo([x, 2.070, lz], [x, 2.076, lz], rr - 0.010, rr - 0.014, 20), 'lamp_lens');
      mb.addGeo(cylinderGeo([x, 2.072, lz - 0.008], [x, 2.078, lz - 0.008], 0.014, 0.012, 12), 'light_front');
    }
    // Small amber indicator lamp at the inner edge of the pod.
    mb.addGeo(cylinderGeo([side * 0.283, 2.046, 0.430], [side * 0.283, 2.062, 0.430], 0.016, 0.014, 12), 'light_amber');
    out[name] = makeObject(name, mb, { origin: [side * 0.43, 2.055, 0.43] });
  }
  return out;
}

export function buildTaillights() {
  const out = {};
  for (const side of [-1, 1]) {
    const name = side < 0 ? 'taillight_l' : 'taillight_r';
    const mb = new MeshBuilder();
    mb.addGeo(chamferBoxGeo([side * 0.415, -2.004, 0.660], [0.450, 0.026, 0.138], 0.012), 'chrome');
    mb.addGeo(chamferBoxGeo([side * 0.415, -2.013, 0.660], [0.426, 0.024, 0.116], 0.008), 'grille_dark');
    // Inner red, amber indicator, outer red; small white reverse lamp below.
    mb.addGeo(chamferBoxGeo([side * 0.278, -2.027, 0.665], [0.132, 0.014, 0.084], 0.007), 'light_rear');
    mb.addGeo(chamferBoxGeo([side * 0.400, -2.027, 0.665], [0.074, 0.014, 0.070], 0.006), 'light_amber');
    mb.addGeo(chamferBoxGeo([side * 0.524, -2.027, 0.665], [0.132, 0.014, 0.084], 0.007), 'light_rear');
    mb.addGeo(chamferBoxGeo([side * 0.400, -2.024, 0.618], [0.074, 0.012, 0.022], 0.005), 'light_front');
    out[name] = makeObject(name, mb, { origin: [side * 0.415, -2.03, 0.66] });
  }
  return out;
}

export function buildMirrors(damaged = false) {
  const out = {};
  for (const side of [-1, 1]) {
    const name = side < 0 ? 'mirror_l' : 'mirror_r';
    const mb = new MeshBuilder();
    // Short stalk from the shoulder at the A-pillar base.
    mb.addGeo(beamGeo([side * 0.700, 0.600, 0.862], [side * 0.752, 0.588, 0.892], 0.024, 0.018, 0.006), 'steel_dark');
    // Compact teardrop housing.
    const podPts = [
      [0.000, 0.050], [0.024, 0.036], [0.030, 0.000], [0.022, -0.042], [0.000, -0.056],
      [-0.002, -0.056], [-0.032, -0.040], [-0.040, 0.002], [-0.030, 0.036],
    ];
    const pod = (x, s, hz) => podPts.map(([py, pz]) => [x, 0.574 + py, 0.902 + pz * hz]);
    const hx = side * 0.785;
    mb.addGeo(loftRingsGeo([
      pod(hx - side * 0.038, 0.72, 0.78),
      pod(hx - side * 0.012, 0.98, 0.98),
      pod(hx + side * 0.016, 0.94, 0.94),
      pod(hx + side * 0.032, 0.66, 0.70),
    ], true, true), 'paint_primary');
    // Rear-facing mirror glass on the -Y face.
    mb.addGeo(chamferBoxGeo([side * 0.785, 0.522, 0.904], [0.060, 0.010, 0.046], 0.004), 'glass_dark');
    const origin = [side * 0.712, 0.596, 0.868];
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
  const wingY = -1.935, wingZ = 0.995;
  const wingZAt = (x) => wingZ + 0.008 * (1 - Math.pow(clamp(Math.abs(x) / 0.71, 0, 1), 2));
  const ringAtX = (x) => airfoil.map(([ly, lz]) => [
    x,
    wingY + ly * ca - lz * sa,
    wingZAt(x) + ly * sa + lz * ca,
  ]);
  const spans = [
    [-0.705, -0.305, 'paint_primary'],
    [-0.305, -0.195, 'paint_secondary'],
    [-0.195, 0.195, 'paint_primary'],
    [0.195, 0.305, 'paint_secondary'],
    [0.305, 0.705, 'paint_primary'],
  ];
  for (const [x0, x1, mat] of spans) {
    mb.addGeo(loftRingsGeo([ringAtX(x0), ringAtX(x1)], true, true), mat);
  }
  // Slim end plates and swept body-colour pylons seated into the deck.
  for (const side of [-1, 1]) {
    mb.addGeo(chamferBoxGeo([side * 0.718, wingY, wingZ + 0.004], [0.016, 0.214, 0.074], 0.008, eulerMat(-0.07, 0, 0)), 'paint_primary');
    const deckZ = shoulderTopZ(-1.945, 0.42) + 0.004;
    const pylon = (yc, hy, hx, z, ch) => roundedRectProfile(-hx, hx, -hy, hy, ch).map(([pu, pv]) => [side * 0.42 + pu, yc + pv, z]);
    mb.addGeo(loftRingsGeo([
      pylon(wingY + 0.056, 0.082, 0.036, deckZ - 0.008, 0.012),
      pylon(wingY + 0.040, 0.066, 0.030, deckZ + 0.022, 0.012),
      pylon(wingY + 0.018, 0.050, 0.024, wingZ - 0.008, 0.010),
    ], true, true), 'paint_primary');
  }
  if (damaged) {
    dentList(mb, [
      [[-0.54, wingY - 0.02, wingZ + 0.02], 0.40, 0.022, [0.15, 0, -1], 1.8],
      [[0.32, wingY + 0.04, wingZ + 0.01], 0.24, 0.012, [0, 0.4, -1], 2.0],
    ]);
    // Slight bend across the wing toward the damaged left side.
    for (const p of mb.verts) {
      const t = clamp((-p[0] - 0.10) / 0.62, 0, 1);
      p[2] -= 0.018 * t * t;
    }
  }
  return makeObject('spoiler', mb, { origin: [0, wingY, wingZ] });
}
