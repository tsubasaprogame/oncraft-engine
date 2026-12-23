// Explicit body-shell attachment mounts for the Scorpione RS. The body shell
// is authored first; every bolt-on part below references one of these anchors
// (Blender authoring frame: +X right, +Y forward, +Z up) and the same table is
// published as body_mounts.json for future tuning / part swapping.
import { DIM, CAR_ID, topSurfaceZ, halfWidth } from 'design.js';
import {
  sidePoint, sideOffsetPoint, sideVAtZ, loftSidePoint, outerSideX,
  roofSurface, wsPoint, WS_N, rgPoint, RG_N, sideGlassPoint,
  shoulderTopZ,
} from 'surfaces.js';

const WHEEL_Z = DIM.wheelRadius;

function unit(v) {
  const l = Math.hypot(v[0], v[1], v[2]) || 1;
  return [v[0] / l, v[1] / l, v[2] / l];
}

function sideAt(side, y, z, off = 0) {
  return sideOffsetPoint(side, y, sideVAtZ(y, z), off);
}

function buildMounts() {
  const m = {};

  m.body_shell = {
    part: 'body_shell', kind: 'structural',
    anchor: [0, 0, 0.52], pivot: [0, 0, 0.52], normal: [0, 0, 1],
    note: 'Master body; all other mounts are expressed in this frame.',
  };

  // ------------------------------------------------------------ lids --------
  const hoodHingeY = 0.672;
  const hoodPivot = [0, hoodHingeY, shoulderTopZ(hoodHingeY, 0) + 0.009];
  m.hood = {
    part: 'hood', kind: 'panel',
    anchor: [0, 1.22, shoulderTopZ(1.22, 0) + 0.009],
    pivot: hoodPivot,
    normal: unit([0, 0.238, 0.971]),
    points: [
      [0, hoodHingeY, shoulderTopZ(hoodHingeY, 0) + 0.009],
      [0, 1.88, shoulderTopZ(1.88, 0) + 0.009],
      [-0.46, 1.80, shoulderTopZ(1.80, -0.46) + 0.009],
      [0.46, 1.80, shoulderTopZ(1.80, 0.46) + 0.009],
    ],
  };

  const ecHingeY = -1.328;
  const ecPivot = [0, ecHingeY, shoulderTopZ(ecHingeY, 0) + 0.009];
  m.engine_cover = {
    part: 'engine_cover', kind: 'panel',
    anchor: [0, -1.60, shoulderTopZ(-1.60, 0) + 0.009],
    pivot: ecPivot,
    normal: unit([0, -0.092, 0.996]),
    points: [
      [0, ecHingeY, shoulderTopZ(ecHingeY, 0) + 0.009],
      [0, -1.86, shoulderTopZ(-1.86, 0) + 0.009],
      [-0.50, -1.82, shoulderTopZ(-1.82, -0.50) + 0.009],
      [0.50, -1.82, shoulderTopZ(-1.82, 0.50) + 0.009],
    ],
  };

  const louverMid = rgPoint(0.5, 0.5);
  m.rear_louvers = {
    part: 'rear_louvers', kind: 'cosmetic',
    anchor: [louverMid[0], louverMid[1], louverMid[2] + 0.016],
    pivot: [0, -0.95, louverMid[2] + 0.016],
    normal: RG_N,
    note: 'Slatted panel clipped to the fastback rear glass.',
  };

  const roofMidY = -0.270;
  m.roof = {
    part: 'roof', kind: 'panel',
    anchor: [0, roofMidY, roofSurface(0, roofMidY) + 0.002],
    pivot: [0, roofMidY, roofSurface(0, roofMidY) + 0.002],
    normal: [0, 0, 1],
    points: [
      [-0.55, 0.03, roofSurface(0.55, 0.03) - 0.010],
      [0.55, 0.03, roofSurface(0.55, 0.03) - 0.010],
      [-0.55, -0.57, roofSurface(0.55, -0.57) - 0.010],
      [0.55, -0.57, roofSurface(0.55, -0.57) - 0.010],
    ],
  };

  m.cabin_frame = {
    part: 'cabin_frame', kind: 'structural',
    anchor: [0, -0.28, 1.04], pivot: [0, -0.28, 1.04], normal: [0, 0, 1],
  };

  m.interior = {
    part: 'interior', kind: 'cosmetic',
    anchor: [0, -0.10, 0.74], pivot: [0, -0.10, 0.74], normal: [0, 0, 1],
  };

  // ------------------------------------------------------- side panels ------
  for (const side of [-1, 1]) {
    const sfx = side < 0 ? 'l' : 'r';
    const doorHinge = sideOffsetPoint(side, 0.760, sideVAtZ(0.760, 0.58), 0.0);
    m[`door_f${sfx}`] = {
      part: `door_f${sfx}`, kind: 'panel',
      anchor: sideAt(side, -0.09, 0.62, 0.010),
      pivot: [doorHinge[0], 0.760, 0.58],
      normal: [side, 0, 0],
      points: [
        [doorHinge[0], 0.760, 0.80],
        [doorHinge[0], 0.760, 0.36],
        [sideOffsetPoint(side, -0.835, sideVAtZ(-0.835, 0.80), 0.010)[0], -0.835, 0.80],
      ],
    };

    const rocker = sideOffsetPoint(side, 0.0, sideVAtZ(0.0, 0.285), 0.012);
    m[`rocker_${sfx}`] = {
      part: `rocker_${sfx}`, kind: 'panel',
      anchor: rocker, pivot: rocker, normal: [side, 0, 0],
      points: [
        [sideOffsetPoint(side, 0.72, sideVAtZ(0.72, 0.285), 0.012)[0], 0.72, 0.285],
        [sideOffsetPoint(side, -0.78, sideVAtZ(-0.78, 0.285), 0.012)[0], -0.78, 0.285],
      ],
    };

    for (const axle of ['front', 'rear']) {
      const axleY = axle === 'front' ? DIM.frontAxleY : DIM.rearAxleY;
      const key = `fender_${axle === 'front' ? 'f' : 'r'}${sfx}`;
      m[key] = {
        part: key, kind: 'panel',
        anchor: [side * (outerSideX(axleY, 0.50) + 0.060), axleY, WHEEL_Z],
        pivot: [side * 0.94, axleY, WHEEL_Z],
        normal: [side, 0, 0],
        points: [
          [side * 0.972, axleY, WHEEL_Z + DIM.archRadius],
          [side * 0.972, axleY + DIM.archRadius * 0.72, WHEEL_Z + 0.10],
          [side * 0.972, axleY - DIM.archRadius * 0.72, WHEEL_Z + 0.10],
        ],
      };
    }
  }

  // --------------------------------------------------------- fascias --------
  m.bumper_front = {
    part: 'bumper_front', kind: 'bumper',
    anchor: [0, 2.080, 0.365], pivot: [0, 1.90, 0.365], normal: [0, 1, 0],
    points: [
      [-0.56, 2.075, 0.365], [0.56, 2.075, 0.365],
      [-0.862, 1.760, 0.365], [0.862, 1.760, 0.365],
    ],
  };
  m.bumper_rear = {
    part: 'bumper_rear', kind: 'bumper',
    anchor: [0, -2.045, 0.365], pivot: [0, -1.88, 0.365], normal: [0, -1, 0],
    points: [
      [-0.54, -2.035, 0.365], [0.54, -2.035, 0.365],
      [-0.830, -1.780, 0.365], [0.830, -1.780, 0.365],
    ],
  };
  m.grille = {
    part: 'grille', kind: 'cosmetic',
    anchor: [0, 2.060, 0.415], pivot: [0, 2.060, 0.415], normal: [0, 1, 0],
  };

  for (const side of [-1, 1]) {
    const sfx = side < 0 ? 'l' : 'r';
    m[`headlight_${sfx}`] = {
      part: `headlight_${sfx}`, kind: 'light',
      anchor: [side * 0.430, 2.044, 0.428], pivot: [side * 0.430, 2.044, 0.428],
      normal: [0, 1, 0],
      points: [
        [side * 0.300, 2.044, 0.432],
        [side * 0.520, 2.044, 0.428],
      ],
    };
    m[`taillight_${sfx}`] = {
      part: `taillight_${sfx}`, kind: 'light',
      anchor: [side * 0.415, -2.028, 0.660], pivot: [side * 0.415, -2.028, 0.660],
      normal: [0, -1, 0],
      points: [
        [side * 0.200, -2.028, 0.660],
        [side * 0.625, -2.028, 0.660],
      ],
    };
    const mirrorBase = sideOffsetPoint(side, 0.590, sideVAtZ(0.590, 0.870), 0.0);
    m[`mirror_${sfx}`] = {
      part: `mirror_${sfx}`, kind: 'cosmetic',
      anchor: mirrorBase,
      pivot: [mirrorBase[0], 0.600, 0.885],
      normal: unit([side, 0, 0.2]),
    };
  }

  // ----------------------------------------------------------- areo ---------
  const spoilerY = -1.935;
  m.spoiler = {
    part: 'spoiler', kind: 'cosmetic',
    anchor: [0, spoilerY, shoulderTopZ(spoilerY, 0) + 0.012],
    pivot: [0, spoilerY, 0.995],
    normal: [0, 0, 1],
    points: [
      [-0.62, spoilerY, shoulderTopZ(spoilerY, 0.42) + 0.004],
      [0.62, spoilerY, shoulderTopZ(spoilerY, 0.42) + 0.004],
    ],
  };

  // ----------------------------------------------------------- glazing ------
  const wsMid = wsPoint(0.5, 0.5);
  m.glass_windshield = {
    part: 'glass_windshield', kind: 'glass',
    anchor: [wsMid[0], wsMid[1], wsMid[2]], pivot: [0, 0.33, 0.99], normal: WS_N,
  };
  const rgMid = rgPoint(0.5, 0.5);
  m.glass_rear = {
    part: 'glass_rear', kind: 'glass',
    anchor: [rgMid[0], rgMid[1], rgMid[2]], pivot: [0, -0.95, 1.02], normal: RG_N,
  };
  for (const side of [-1, 1]) {
    const sfx = side < 0 ? 'l' : 'r';
    const sg = sideGlassPoint(side, 'door', 0.5, 0.5);
    m[`glass_side_${sfx}`] = {
      part: `glass_side_${sfx}`, kind: 'glass',
      anchor: sg, pivot: [side * 0.70, -0.10, 1.02], normal: unit([side, 0, 0.25]),
    };
  }

  // ------------------------------------------------------------ running -----
  m.exhaust = {
    part: 'exhaust', kind: 'cosmetic',
    anchor: [0, -2.02, 0.238], pivot: [0, -2.02, 0.238], normal: [0, -1, 0],
    points: [[-0.42, -2.02, 0.238], [0.42, -2.02, 0.238]],
  };
  m.underbody = {
    part: 'underbody', kind: 'structural',
    anchor: [0, 0, 0.285], pivot: [0, 0, 0.285], normal: [0, 0, -1],
  };
  m.engine = {
    part: 'engine', kind: 'engine',
    anchor: [0, -1.55, 0.54], pivot: [0, -1.55, 0.54], normal: [0, 0, 1],
    note: 'Mid-rear engine under the louvered engine cover.',
  };

  for (const [axle, y] of [['front', DIM.frontAxleY], ['rear', DIM.rearAxleY]]) {
    for (const side of [-1, 1]) {
      const sfx = side < 0 ? 'l' : 'r';
      m[`wheel_${axle === 'front' ? 'f' : 'r'}${sfx}`] = {
        part: 'wheel', kind: 'wheel',
        anchor: [side * DIM.wheelX, y, WHEEL_Z],
        pivot: [side * DIM.wheelX, y, WHEEL_Z],
        normal: [side, 0, 0],
        radius: WHEEL_Z, width: DIM.wheelWidth,
        steered: axle === 'front',
      };
    }
  }
  return m;
}

export const MOUNTS = buildMounts();

export function buildMountsDocument() {
  return {
    schema: 'oncraft.body-mounts',
    version: 1,
    carId: CAR_ID,
    bodyPart: 'body_shell',
    authoringFrame: { forward: '+Y', up: '+Z', right: '+X', units: 'm' },
    modelFrame: { forward: '-Z', up: '+Y', right: '+X', units: 'm' },
    mounts: MOUNTS,
  };
}
