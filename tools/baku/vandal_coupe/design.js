// Dimensions, body curves, material palette and liveries for the Vandal Coupe.
import bpy from 'bpy';
import { curveValue, smoothstep, clamp, lerp, ensureMat, hexToLinear } from 'lib.js';

export const CAR_ID = 'vandal_coupe';
export const CAR_NAME = 'Vandal Coupe';
export const OUT_DIR = 'race-assets/cars/vandal_coupe';

// Blender authoring frame: +X right, +Y forward (nose), +Z up.
// Exported GLB is Y-up: forward -Z, up +Y, right +X.
export const DIM = {
  noseY: 2.32,
  tailY: -2.32,
  wheelRadius: 0.335,
  wheelWidth: 0.27,
  wheelX: 0.81,
  wheelTrack: 1.62,
  frontAxleY: 1.36,
  rearAxleY: -1.34,
  wheelbase: 2.70,
  archRadius: 0.392,
};

export const LIVERIES = [
  {
    id: 'sunset_rebel',
    name: 'Sunset Rebel',
    primary: '#D8461C',
    secondary: '#F3ECD8',
  },
  {
    id: 'midnight_viper',
    name: 'Midnight Viper',
    primary: '#1C2C4F',
    secondary: '#E2B23C',
  },
  {
    id: 'toxic_fury',
    name: 'Toxic Fury',
    primary: '#93B21E',
    secondary: '#1B1C20',
  },
  {
    id: 'crimson_widow',
    name: 'Crimson Widow',
    primary: '#8E1630',
    secondary: '#D5D8DC',
  },
];

// ------------------------------------------------------------- materials ----
export function ensureCarMaterials() {
  ensureMat('paint_primary', LIVERIES[0].primary, 0.40, 0.30);
  ensureMat('paint_secondary', LIVERIES[0].secondary, 0.22, 0.40);
  ensureMat('steel_dark', '#34383E', 0.80, 0.42);
  ensureMat('rim_steel', '#B4BAC0', 0.88, 0.25);
  ensureMat('chrome', '#D2D6DA', 1.0, 0.14);
  ensureMat('grille_dark', '#111317', 0.35, 0.58);
  ensureMat('rubber', '#141414', 0.0, 0.93);
  ensureMat('interior_dark', '#191A1D', 0.05, 0.85);
  ensureMat('glass_dark', '#182630', 0.35, 0.06);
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
    p.inputs.get('Roughness').default_value = 0.30;
    s.inputs.get('Metallic').default_value = 0.22;
    s.inputs.get('Roughness').default_value = 0.40;
  }
  matP.diffuse_color = [...hexToLinear(livery.primary), 1.0];
  matS.diffuse_color = [...hexToLinear(livery.secondary), 1.0];
}

// ---------------------------------------------------------- body curves -----
const HALF_WIDTH_KEYS = [
  [-2.32, 0.800], [-2.22, 0.858], [-2.04, 0.888], [-1.70, 0.908],
  [-1.34, 0.925], [-0.95, 0.903], [-0.30, 0.890], [0.30, 0.890],
  [0.86, 0.903], [1.36, 0.925], [1.75, 0.906], [2.02, 0.878],
  [2.20, 0.822], [2.32, 0.752],
];

const Z_TOP_KEYS = [
  [-2.32, 0.842], [-2.22, 0.870], [-2.02, 0.882], [-1.70, 0.888],
  [-1.30, 0.892], [-0.75, 0.894], [0.0, 0.890], [0.50, 0.886],
  [0.84, 0.880], [1.20, 0.866], [1.65, 0.838], [2.00, 0.792],
  [2.20, 0.742], [2.32, 0.692],
];

export function halfWidth(y) {
  return curveValue(HALF_WIDTH_KEYS, y);
}

export function bottomZ(y) {
  let z = 0.24;
  if (y > 1.95) z += 0.095 * smoothstep(1.95, 2.32, y);
  if (y < -1.96) z += 0.100 * smoothstep(-1.96, -2.32, y);
  return z;
}

// Half cross-section points [x, z] from bottom center (0) up the right side to top center (13).
// Side points frame the lower livery band (3..5) and the wheel arch (4..10).
export function halfSection(y) {
  const W = halfWidth(y);
  const zT = curveValue(Z_TOP_KEYS, y);
  const zB = bottomZ(y);
  const h = Math.max(zT - zB, 0.10);
  const pts = [
    [0, zB],
    [0.34 * W, zB],
    [0.72 * W, zB + 0.004],
    [0.845 * W, zB + 0.040 * h],
    [0.910 * W, zB + 0.110 * h],
    [0.962 * W, zB + 0.237 * h],
    [0.992 * W, zB + 0.408 * h],
    [1.000 * W, zB + 0.592 * h],
    [0.992 * W, zB + 0.754 * h],
    [0.970 * W, zB + 0.873 * h],
    [0.935 * W, zB + 0.942 * h],
    [0.895 * W, zB + 0.975 * h],
    [0.705 * W, zT],
    [0, zT + 0.024],
  ];
  return { pts, W, zT, zB, h };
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
  -2.32, -2.28, -2.23, -2.17, -2.10, -2.02, -1.93, -1.83, -1.72, -1.60,
  -1.48, -1.36, -1.24, -1.12, -1.00, -0.88, -0.76, -0.64, -0.52, -0.40,
  -0.28, -0.16, -0.04, 0.08, 0.20, 0.32, 0.44, 0.56, 0.68, 0.80,
  0.92, 1.04, 1.16, 1.28, 1.40, 1.52, 1.64, 1.76, 1.88, 1.99,
  2.09, 2.18, 2.25, 2.30, 2.32,
];

// Height of the visible top surface at (y, x) (hood/trunk deck with crowned shoulder).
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

// Point on the body side surface; v in [0,1] spans rocker trim (p3) to shoulder top (p11).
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
export const PARTS = [
  ['body_shell', 1120, 'structural', false],
  ['underbody', 150, 'structural', false],
  ['engine', 230, 'engine', true],
  ['rocker_l', 18, 'panel', true],
  ['rocker_r', 18, 'panel', true],
  ['hood', 95, 'panel', true],
  ['trunk', 80, 'panel', true],
  ['roof', 70, 'panel', false],
  ['door_fl', 95, 'panel', true],
  ['door_fr', 95, 'panel', true],
  ['fender_fl', 55, 'panel', true],
  ['fender_fr', 55, 'panel', true],
  ['fender_rl', 55, 'panel', true],
  ['fender_rr', 55, 'panel', true],
  ['bumper_front', 90, 'bumper', true],
  ['bumper_rear', 85, 'bumper', true],
  ['glass_windshield', 32, 'glass', true],
  ['glass_rear', 32, 'glass', true],
  ['glass_side_l', 18, 'glass', true],
  ['glass_side_r', 18, 'glass', true],
  ['cabin_frame', 140, 'structural', false],
  ['interior', 85, 'cosmetic', false],
  ['grille', 22, 'cosmetic', false],
  ['headlight_l', 16, 'light', false],
  ['headlight_r', 16, 'light', false],
  ['taillight_l', 12, 'light', false],
  ['taillight_r', 12, 'light', false],
  ['exhaust', 32, 'cosmetic', false],
  ['mirror_l', 8, 'cosmetic', true],
  ['mirror_r', 8, 'cosmetic', true],
  ['spoiler', 24, 'cosmetic', false],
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
    class: 'muscle',
    description: 'Two-door fastback muscle coupe built for street derbies.',
    license: 'Original procedural asset generated with Baku (tools/baku/vandal_coupe) (CC0-1.0)',
    physics: {
      massKg: 1120,
      chassisHalfExtents: [0.86, 0.36, 2.02],
      wheelbaseM: DIM.wheelbase,
      trackWidthM: DIM.wheelTrack,
      wheelRadiusM: DIM.wheelRadius,
      wheelWidthM: DIM.wheelWidth,
      driveMode: 'REAR_WHEEL_DRIVE',
      engineMaxTorqueNm: 560,
      engineMaxRpm: 6200,
      engineMinRpm: 1100,
      gearRatios: [2.9, 1.85, 1.32, 1.0, 0.78],
      differentialRatio: 3.55,
    },
    visual: {
      modelFrame: { forward: '-Z', up: '+Y', right: '+X', units: 'm' },
      manifest: 'truck_manifest.json',
      wheelModel: 'wheel.glb',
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
