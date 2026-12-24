// Dimensions, body curves, material palette, liveries and parts for the
// Scorpione RS: an original wedge fastback rally coupe (Lancia 037-inspired).
// The body shell is the single source of shape; every other part bolts onto
// explicit mounts published in body_mounts.json (see mounts.js).
import bpy from 'bpy';
import { curveValue, smoothstep, clamp, lerp, ensureMat, hexToLinear } from 'lib.js';

export const CAR_ID = 'scorpione_rs';
export const CAR_NAME = 'Scorpione RS';
export const OUT_DIR = 'race-assets/cars/scorpione_rs';

// Blender authoring frame: +X right, +Y forward (nose), +Z up.
// Exported GLB is Y-up: forward -Z, up +Y, right +X.
export const DIM = {
  noseY: 2.04,
  tailY: -2.00,
  wheelRadius: 0.335,
  wheelWidth: 0.285,
  wheelX: 0.815,
  wheelTrack: 1.63,
  frontAxleY: 1.20,
  rearAxleY: -1.26,
  wheelbase: 2.46,
  archRadius: 0.405,
};

export const LIVERIES = [
  { id: 'rosso_furia', name: 'Rosso Furia', primary: '#C4221C', secondary: '#F2ECDA' },
  { id: 'blu_corsa', name: 'Blu Corsa', primary: '#1B3A6E', secondary: '#E8BE45' },
  { id: 'giallo_sole', name: 'Giallo Sole', primary: '#E3A418', secondary: '#1D1E22' },
  { id: 'bianco_neve', name: 'Bianco Neve', primary: '#E7E3DA', secondary: '#C3262A' },
];

// ------------------------------------------------------------- materials ----
export function ensureCarMaterials() {
  ensureMat('paint_primary', LIVERIES[0].primary, 0.40, 0.28);
  ensureMat('paint_secondary', LIVERIES[0].secondary, 0.24, 0.38);
  ensureMat('steel_dark', '#34383E', 0.80, 0.42);
  ensureMat('rim_steel', '#B4BAC0', 0.88, 0.25);
  ensureMat('chrome', '#D2D6DA', 1.0, 0.14);
  ensureMat('grille_dark', '#111317', 0.35, 0.58);
  ensureMat('rubber', '#141414', 0.0, 0.93);
  ensureMat('interior_dark', '#191A1D', 0.05, 0.85);
  ensureMat('glass_dark', '#16242E', 0.35, 0.06);
  ensureMat('light_front', '#FFF2CC', 0.0, 0.15, '#FFF2CC', 2.4);
  ensureMat('lamp_lens', '#4C5862', 0.35, 0.18);
  ensureMat('light_amber', '#E8921A', 0.0, 0.20, '#FF8A00', 1.5);
  ensureMat('light_rear', '#D3170F', 0.0, 0.20, '#FF2A1C', 1.8);
  ensureMat('brake_disc', '#70757A', 0.85, 0.50);
  ensureMat('caliper', '#C9301E', 0.30, 0.42);
}

function principled(mat) {
  return Array.from(mat.node_tree.nodes).find((n) => n.type === 'BSDF_PRINCIPLED');
}

export function setLivery(livery, damaged = false) {
  const matP = bpy.data.materials.get('paint_primary');
  const matS = bpy.data.materials.get('paint_secondary');
  const p = principled(matP);
  const s = principled(matS);
  p.inputs.get('Base Color').default_value = [...hexToLinear(livery.primary), 1.0];
  s.inputs.get('Base Color').default_value = [...hexToLinear(livery.secondary), 1.0];
  if (damaged) {
    p.inputs.get('Metallic').default_value = 0.12;
    p.inputs.get('Roughness').default_value = 0.64;
    s.inputs.get('Metallic').default_value = 0.08;
    s.inputs.get('Roughness').default_value = 0.68;
  } else {
    p.inputs.get('Metallic').default_value = 0.40;
    p.inputs.get('Roughness').default_value = 0.28;
    s.inputs.get('Metallic').default_value = 0.24;
    s.inputs.get('Roughness').default_value = 0.38;
  }
  matP.diffuse_color = [...hexToLinear(livery.primary), 1.0];
  matS.diffuse_color = [...hexToLinear(livery.secondary), 1.0];
}

// ---------------------------------------------------------- body curves -----
const HALF_WIDTH_KEYS = [
  [-2.00, 0.800], [-1.90, 0.855], [-1.72, 0.886], [-1.26, 0.900],
  [-0.86, 0.872], [-0.30, 0.842], [0.30, 0.842], [0.70, 0.858],
  [1.20, 0.890], [1.58, 0.874], [1.82, 0.826], [1.96, 0.772], [2.04, 0.720],
];

// Wedge profile: tall louvered engine deck falling steadily to a low nose.
const Z_TOP_KEYS = [
  [-2.00, 0.826], [-1.88, 0.856], [-1.62, 0.885], [-1.26, 0.904],
  [-0.95, 0.910], [-0.60, 0.898], [-0.25, 0.880], [0.15, 0.866],
  [0.60, 0.848], [0.90, 0.792], [1.20, 0.722], [1.55, 0.648],
  [1.82, 0.580], [1.98, 0.520], [2.04, 0.480],
];

export function halfWidth(y) {
  return curveValue(HALF_WIDTH_KEYS, y);
}

export function bottomZ(y) {
  let z = 0.222;
  if (y > 1.86) z += 0.045 * smoothstep(1.86, 2.04, y);
  if (y < -1.86) z += 0.050 * smoothstep(-1.86, -2.00, y);
  return z;
}

// Raised front fender crests flanking the low hood (classic 037 wedge).
export function fenderRidge(y) {
  return 0.052 * smoothstep(0.55, 1.15, y) * (1 - 0.30 * smoothstep(1.60, 2.04, y));
}

// Half cross-section points [x, z] from bottom center (0) up the right side to
// top center (13). Indices 3..11 are the side surface used by panels/glass.
export function halfSection(y) {
  const W = halfWidth(y);
  const zT = curveValue(Z_TOP_KEYS, y);
  const zB = bottomZ(y);
  const h = Math.max(zT - zB, 0.10);
  const ridge = fenderRidge(y);
  const pts = [
    [0, zB],
    [0.34 * W, zB],
    [0.72 * W, zB + 0.004],
    [0.855 * W, zB + 0.030 * h],
    [0.935 * W, zB + 0.105 * h],
    [0.988 * W, zB + 0.275 * h],
    [1.000 * W, zB + 0.480 * h],
    [0.996 * W, zB + 0.690 * h],
    [0.978 * W, zB + 0.850 * h],
    [0.942 * W, zB + 0.925 * h],
    [0.892 * W, zT + ridge * 0.50],
    [0.820 * W, zT + ridge],
    [0.500 * W, zT],
    [0, zT + 0.018],
  ];
  return { pts, W, zT, zB, h, ridge };
}

// Closed ring of 26 points: bottom center -> right side up -> top center -> left side down.
export function ringAt(y) {
  const { pts } = halfSection(y);
  const ring = [];
  for (let i = 0; i <= 13; i++) ring.push([pts[i][0], y, pts[i][1]]);
  for (let i = 12; i >= 1; i--) ring.push([-pts[i][0], y, pts[i][1]]);
  return ring;
}

export const Y_STATIONS = [
  -2.00, -1.96, -1.91, -1.84, -1.76, -1.66, -1.56, -1.46, -1.36, -1.26,
  -1.16, -1.06, -0.96, -0.86, -0.76, -0.66, -0.56, -0.46, -0.36, -0.26,
  -0.16, -0.06, 0.04, 0.14, 0.24, 0.34, 0.44, 0.54, 0.64, 0.74,
  0.84, 0.94, 1.04, 1.14, 1.24, 1.34, 1.44, 1.54, 1.64, 1.74,
  1.84, 1.92, 1.98, 2.02, 2.04,
];

// Height of the visible top surface at (y, x): hood valley between raised
// front fender crests, flat engine deck and rounded shoulders.
export function topSurfaceZ(y, x) {
  const { pts } = halfSection(y);
  const ax = Math.abs(x);
  const p10 = pts[10], p11 = pts[11], p12 = pts[12], p13 = pts[13];
  if (ax >= p10[0]) return p10[1];
  if (ax >= p11[0]) {
    const t = (ax - p11[0]) / Math.max(p10[0] - p11[0], 1e-6);
    return lerp(p11[1], p10[1], t);
  }
  if (ax >= p12[0]) {
    const t = (ax - p12[0]) / Math.max(p11[0] - p12[0], 1e-6);
    return lerp(p12[1], p11[1], t);
  }
  const t = ax / Math.max(p12[0], 1e-6);
  return lerp(p13[1], p12[1], t);
}

// Point on the body side surface; v in [0,1] spans lower body (p3) to fender
// shoulder/crest (p11).
export function sidePoint(side, y, v) {
  const { pts } = halfSection(y);
  const f = 3 + clamp(v, 0, 1) * 8;
  const i0 = Math.min(10, Math.floor(f));
  const t = f - i0;
  const x = lerp(pts[i0][0], pts[i0 + 1][0], t) * side;
  const z = lerp(pts[i0][1], pts[i0 + 1][1], t);
  return [x, y, z];
}

// --------------------------------------------------------- spec helpers -----
// [id, massKg, kind, detachable]. The shell is intentionally the only
// structural body piece; bumpers, arches, doors, lids, glass and wing all ride
// on replaceable mounts (mounts.js / body_mounts.json) for future tuning.
export const PARTS = [
  ['body_shell', 1080, 'structural', false],
  ['underbody', 140, 'structural', false],
  ['engine', 245, 'engine', true],
  ['hood', 78, 'panel', true],
  ['engine_cover', 72, 'panel', true],
  ['rear_louvers', 18, 'cosmetic', true],
  ['roof', 58, 'panel', false],
  ['cabin_frame', 120, 'structural', false],
  ['interior', 78, 'cosmetic', false],
  ['rocker_l', 16, 'panel', true],
  ['rocker_r', 16, 'panel', true],
  ['door_fl', 82, 'panel', true],
  ['door_fr', 82, 'panel', true],
  ['fender_fl', 48, 'panel', true],
  ['fender_fr', 48, 'panel', true],
  ['fender_rl', 48, 'panel', true],
  ['fender_rr', 48, 'panel', true],
  ['bumper_front', 62, 'bumper', true],
  ['bumper_rear', 58, 'bumper', true],
  ['spoiler', 22, 'cosmetic', true],
  ['glass_windshield', 28, 'glass', true],
  ['glass_rear', 26, 'glass', true],
  ['glass_side_l', 16, 'glass', true],
  ['glass_side_r', 16, 'glass', true],
  ['grille', 16, 'cosmetic', false],
  ['headlight_l', 14, 'light', false],
  ['headlight_r', 14, 'light', false],
  ['taillight_l', 10, 'light', false],
  ['taillight_r', 10, 'light', false],
  ['exhaust', 28, 'cosmetic', false],
  ['mirror_l', 7, 'cosmetic', true],
  ['mirror_r', 7, 'cosmetic', true],
];

export function buildManifest() {
  const R = DIM.wheelRadius;
  const x = DIM.wheelX;
  const fz = -DIM.frontAxleY;
  const rz = -DIM.rearAxleY;
  return {
    wheelModels: [],
    wheels: [
      { index: 0, axle: 'front', side: 'left', center: [-x, R, fz], steered: true, rotation: [0, 0, 0, 1] },
      { index: 1, axle: 'front', side: 'right', center: [x, R, fz], steered: true, rotation: [0, 0, 0, 1] },
      { index: 2, axle: 'rear', side: 'left', center: [-x, R, rz], steered: false, rotation: [0, 0, 0, 1] },
      { index: 3, axle: 'rear', side: 'right', center: [x, R, rz], steered: false, rotation: [0, 0, 0, 1] },
    ],
  };
}

export function buildSpec() {
  return {
    schema: 'oncraft.race-car',
    version: 1,
    id: CAR_ID,
    name: CAR_NAME,
    class: 'rally',
    description:
      'Two-door wedge fastback rally coupe with a mid-rear supercharged engine; body shell carries replaceable part mounts.',
    license: 'Original procedural asset generated with Baku (tools/baku/scorpione_rs) (CC0-1.0)',
    physics: {
      massKg: 1060,
      chassisHalfExtents: [0.88, 0.33, 1.90],
      wheelbaseM: DIM.wheelbase,
      trackWidthM: DIM.wheelTrack,
      wheelRadiusM: DIM.wheelRadius,
      wheelWidthM: DIM.wheelWidth,
      driveMode: 'REAR_WHEEL_DRIVE',
      engineMaxTorqueNm: 430,
      engineMaxRpm: 7600,
      engineMinRpm: 1200,
      gearRatios: [3.15, 2.02, 1.45, 1.08, 0.85],
      differentialRatio: 3.90,
    },
    visual: {
      modelFrame: { forward: '-Z', up: '+Y', right: '+X', units: 'm' },
      manifest: 'truck_manifest.json',
      wheelModel: 'wheel.glb',
      mounts: 'body_mounts.json',
      defaultLivery: LIVERIES[0].id,
      liveries: LIVERIES.map((livery) => ({
        id: livery.id,
        name: livery.name,
        primaryColor: livery.primary,
        secondaryColor: livery.secondary,
        bodyModel: `body_${livery.id}.glb`,
        bodyModelDamaged: `body_${livery.id}_damaged.glb`,
      })),
      parts: PARTS.map(([name, mass, kind, detachable]) => ({
        id: name,
        node: name,
        massKg: mass,
        kind,
        detachable,
      })),
    },
    damage: {
      stages: [
        { id: 'clean', healthRatioMin: 0.5, modelField: 'bodyModel' },
        { id: 'damaged', healthRatioMin: 0.0, modelField: 'bodyModelDamaged' },
      ],
      defaultImpactThresholdJ: 180.0,
    },
  };
}
