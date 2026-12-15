// Engine, underbody running gear and exhaust for the Vandal Coupe.
import {
  V, MeshBuilder, makeObject, chamferBoxGeo, cylinderGeo, beamGeo, eulerMat,
} from 'lib.js';

export function buildEngine() {
  const mb = new MeshBuilder();
  const cy = 1.30;

  // Block, oil pan, bellhousing and engine mounts. Tops are kept below the
  // hood underside (~0.78..0.86) so nothing pokes through the panel.
  mb.addGeo(chamferBoxGeo([0, cy, 0.585], [0.44, 0.60, 0.24], 0.035), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, cy - 0.03, 0.450], [0.30, 0.46, 0.09], 0.024), 'steel_dark');
  mb.addGeo(cylinderGeo([0, cy - 0.30, 0.540], [0, cy - 0.60, 0.470], 0.180, 0.120, 16), 'steel_dark');
  for (const side of [-1, 1]) {
    mb.addGeo(chamferBoxGeo([side * 0.27, cy - 0.10, 0.487], [0.09, 0.12, 0.105], 0.02), 'steel_dark');
    mb.addGeo(chamferBoxGeo([side * 0.48, 1.50, 0.490], [0.065, 1.08, 0.065], 0.012), 'steel_dark');
  }

  // V8 cylinder banks: valve covers in the livery secondary colour.
  for (const side of [-1, 1]) {
    const tilt = side * 0.42;
    mb.addGeo(chamferBoxGeo([side * 0.180, cy, 0.690], [0.160, 0.56, 0.095], 0.028, eulerMat(0, tilt, 0)), 'paint_secondary');
    mb.addGeo(chamferBoxGeo([side * 0.208, cy, 0.724], [0.038, 0.50, 0.024], 0.010, eulerMat(0, tilt, 0)), 'chrome');
  }

  // Intake manifold, carb, air cleaner and distributor (all under the hood).
  mb.addGeo(chamferBoxGeo([0, cy, 0.712], [0.19, 0.48, 0.100], 0.026), 'steel_dark');
  mb.addGeo(cylinderGeo([0, cy + 0.04, 0.712], [0, cy + 0.04, 0.742], 0.060, 0.054, 14), 'chrome');
  mb.addGeo(cylinderGeo([0, cy + 0.04, 0.736], [0, cy + 0.04, 0.762], 0.158, 0.154, 20), 'chrome');
  mb.addGeo(cylinderGeo([0, cy + 0.04, 0.762], [0, cy + 0.04, 0.772], 0.066, 0.056, 12), 'paint_secondary');
  mb.addGeo(cylinderGeo([0, 1.035, 0.700], [0, 1.035, 0.748], 0.032, 0.028, 12), 'grille_dark');
  mb.addGeo(cylinderGeo([0, 1.035, 0.748], [0, 1.035, 0.776], 0.046, 0.046, 12), 'paint_secondary');
  for (const side of [-1, 1]) {
    for (let i = 0; i < 4; i++) {
      const p0 = [side * 0.026, 1.035, 0.770];
      const p1 = [side * 0.160, 1.12 + i * 0.115, 0.742];
      mb.addGeo(beamGeo(p0, p1, 0.009, 0.009, 0.003), 'rubber');
    }
  }

  // Front accessory drive: pulleys, alternator, power steering and belt.
  const yp = 1.612;
  mb.addGeo(cylinderGeo([0, yp, 0.585], [0, yp + 0.050, 0.585], 0.082, 0.082, 18), 'rim_steel');
  mb.addGeo(cylinderGeo([0, yp - 0.010, 0.700], [0, yp + 0.045, 0.700], 0.068, 0.068, 18), 'steel_dark');
  mb.addGeo(cylinderGeo([0.250, yp - 0.010, 0.625], [0.250, yp + 0.085, 0.625], 0.054, 0.054, 14), 'steel_dark');
  mb.addGeo(cylinderGeo([0.250, yp + 0.085, 0.625], [0.250, yp + 0.105, 0.625], 0.038, 0.034, 12), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.235, yp - 0.010, 0.600], [-0.235, yp + 0.060, 0.600], 0.058, 0.058, 14), 'steel_dark');
  mb.addGeo(cylinderGeo([-0.235, yp + 0.060, 0.600], [-0.235, yp + 0.078, 0.600], 0.038, 0.034, 12), 'rim_steel');
  mb.addGeo(beamGeo([0, yp + 0.056, 0.650], [0, yp + 0.040, 0.760], 0.026, 0.011, 0.004), 'rubber');
  mb.addGeo(beamGeo([0.080, yp + 0.060, 0.630], [0.250, yp + 0.100, 0.668], 0.026, 0.011, 0.004), 'rubber');
  mb.addGeo(beamGeo([-0.075, yp + 0.058, 0.615], [-0.235, yp + 0.076, 0.650], 0.026, 0.011, 0.004), 'rubber');
  mb.addGeo(beamGeo([-0.080, yp + 0.060, 0.580], [0.080, yp + 0.060, 0.580], 0.033, 0.011, 0.004), 'rubber');

  // Exhaust headers (four pipes per bank into a collector).
  for (const side of [-1, 1]) {
    for (let i = 0; i < 4; i++) {
      const py = 1.075 + i * 0.15;
      mb.addGeo(cylinderGeo([side * 0.240, py, 0.665], [side * 0.325, 1.30, 0.505], 0.026, 0.029, 8), 'rim_steel');
    }
  }

  // Radiator, fan and shroud, lower than the sloping nose underside.
  mb.addGeo(chamferBoxGeo([0, 2.035, 0.595], [0.84, 0.058, 0.30], 0.012), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, 2.035, 0.742], [0.86, 0.068, 0.036], 0.010), 'rim_steel');
  mb.addGeo(chamferBoxGeo([0, 2.035, 0.452], [0.86, 0.068, 0.036], 0.010), 'rim_steel');
  mb.addGeo(cylinderGeo([0, 1.985, 0.598], [0, 2.010, 0.598], 0.175, 0.170, 18, false), 'rim_steel');
  for (let i = 0; i < 4; i++) {
    const ang = i * Math.PI / 2 + 0.35;
    mb.addGeo(chamferBoxGeo(
      [Math.sin(ang) * 0.090, 1.975, 0.598 + Math.cos(ang) * 0.090],
      [0.052, 0.014, 0.148], 0.006, eulerMat(0, ang, 0),
    ), 'steel_dark');
  }
  mb.addGeo(cylinderGeo([0, 1.945, 0.598], [0, 1.990, 0.598], 0.040, 0.040, 12), 'rim_steel');
  mb.addGeo(beamGeo([0.22, 2.030, 0.730], [0.14, 1.640, 0.735], 0.044, 0.044, 0.017), 'rubber');
  mb.addGeo(beamGeo([-0.16, 2.030, 0.490], [-0.13, 1.660, 0.545], 0.044, 0.044, 0.017), 'rubber');

  // Battery, brake booster/master cylinder and overflow tank.
  mb.addGeo(chamferBoxGeo([0.43, 1.86, 0.540], [0.26, 0.20, 0.18], 0.020), 'grille_dark');
  mb.addGeo(chamferBoxGeo([0.43, 1.86, 0.635], [0.24, 0.18, 0.018], 0.006), 'steel_dark');
  for (const bx of [0.34, 0.52]) {
    mb.addGeo(cylinderGeo([bx, 1.86, 0.644], [bx, 1.86, 0.668], 0.017, 0.015, 8), 'chrome');
  }
  mb.addGeo(cylinderGeo([-0.42, 0.955, 0.655], [-0.42, 1.060, 0.655], 0.110, 0.110, 18), 'steel_dark');
  mb.addGeo(cylinderGeo([-0.42, 1.060, 0.655], [-0.42, 1.250, 0.665], 0.046, 0.046, 12), 'rim_steel');
  mb.addGeo(chamferBoxGeo([-0.42, 1.17, 0.730], [0.100, 0.140, 0.064], 0.018), 'chrome');
  mb.addGeo(chamferBoxGeo([-0.50, 1.80, 0.565], [0.135, 0.165, 0.165], 0.030), 'grille_dark');
  mb.addGeo(cylinderGeo([-0.50, 1.80, 0.648], [-0.50, 1.80, 0.674], 0.030, 0.028, 10), 'chrome');

  return makeObject('engine', mb, { origin: [0, 1.30, 0.58] });
}

export function buildUnderbody() {
  const mb = new MeshBuilder();

  // Gearbox and tail housing, hanging below the floor pan.
  mb.addGeo(chamferBoxGeo([0, 0.56, 0.318], [0.27, 0.62, 0.25], 0.035), 'steel_dark');
  mb.addGeo(cylinderGeo([0, 0.26, 0.300], [0, -0.06, 0.285], 0.088, 0.062, 12), 'steel_dark');

  // Driveshaft with yokes and angled joints to the gearbox and pinion.
  mb.addGeo(cylinderGeo([0, -0.06, 0.285], [0, -0.16, 0.222], 0.040, 0.040, 10), 'rim_steel');
  mb.addGeo(cylinderGeo([0, -0.16, 0.222], [0, -1.10, 0.222], 0.042, 0.042, 12), 'rim_steel');
  mb.addGeo(cylinderGeo([0, -1.10, 0.222], [0, -1.22, 0.318], 0.040, 0.040, 10), 'rim_steel');
  mb.addGeo(chamferBoxGeo([0, -0.20, 0.222], [0.075, 0.11, 0.075], 0.014), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, -1.06, 0.232], [0.085, 0.11, 0.085], 0.014), 'steel_dark');

  // Rear differential and axle tubes.
  mb.addGeo(cylinderGeo([0, -1.24, 0.335], [0, -1.45, 0.335], 0.150, 0.135, 14), 'steel_dark');
  mb.addGeo(cylinderGeo([0, -1.45, 0.335], [0, -1.505, 0.335], 0.112, 0.105, 12), 'steel_dark');
  mb.addGeo(cylinderGeo([-0.78, -1.34, 0.335], [0.78, -1.34, 0.335], 0.055, 0.055, 12), 'steel_dark');
  for (const side of [-1, 1]) {
    mb.addGeo(cylinderGeo([side * 0.70, -1.34, 0.335], [side * 0.755, -1.34, 0.335], 0.100, 0.095, 14), 'steel_dark');
  }
  for (let k = 0; k < 8; k++) {
    const a = (k / 8) * Math.PI * 2;
    const bx = Math.cos(a) * 0.118, bz = 0.335 + Math.sin(a) * 0.118;
    mb.addGeo(cylinderGeo([bx, -1.508, bz], [bx, -1.526, bz], 0.013, 0.011, 6), 'rim_steel');
  }

  // Front subframe, steering rack, lower arms and sway bar.
  mb.addGeo(chamferBoxGeo([0, 1.02, 0.212], [1.16, 0.14, 0.10], 0.02), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, 1.72, 0.206], [1.02, 0.10, 0.08], 0.016), 'steel_dark');
  mb.addGeo(cylinderGeo([-0.72, 1.10, 0.204], [0.72, 1.10, 0.204], 0.024, 0.024, 10), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.62, 1.20, 0.216], [0.62, 1.20, 0.216], 0.026, 0.026, 10), 'steel_dark');
  for (const side of [-1, 1]) {
    mb.addGeo(beamGeo([side * 0.34, 1.08, 0.208], [side * 0.68, 1.35, 0.240], 0.085, 0.050, 0.014), 'steel_dark');
    mb.addGeo(beamGeo([side * 0.40, 1.62, 0.206], [side * 0.67, 1.39, 0.230], 0.070, 0.045, 0.014), 'steel_dark');
    mb.addGeo(beamGeo([side * 0.58, 1.20, 0.218], [side * 0.72, 1.36, 0.270], 0.030, 0.026, 0.008), 'rim_steel');
  }

  // Front coil-over struts and rear dampers.
  for (const side of [-1, 1]) {
    mb.addGeo(cylinderGeo([side * 0.60, 1.36, 0.198], [side * 0.60, 1.36, 0.585], 0.058, 0.052, 12), 'steel_dark');
    mb.addGeo(cylinderGeo([side * 0.60, 1.36, 0.380], [side * 0.60, 1.36, 0.520], 0.078, 0.078, 12), 'rim_steel');
    mb.addGeo(cylinderGeo([side * 0.65, -1.47, 0.190], [side * 0.59, -1.31, 0.625], 0.040, 0.036, 10), 'steel_dark');
  }

  // Rear leaf springs.
  for (const side of [-1, 1]) {
    mb.addGeo(chamferBoxGeo([side * 0.575, -1.34, 0.184], [0.058, 1.04, 0.030], 0.008), 'steel_dark');
    mb.addGeo(chamferBoxGeo([side * 0.575, -1.36, 0.208], [0.058, 0.70, 0.026], 0.008), 'steel_dark');
    mb.addGeo(chamferBoxGeo([side * 0.575, -1.36, 0.230], [0.058, 0.40, 0.022], 0.008), 'rim_steel');
  }

  // Fuel tank with straps, brake/fuel lines and filler neck.
  mb.addGeo(chamferBoxGeo([0, -1.96, 0.230], [0.62, 0.44, 0.15], 0.030), 'steel_dark');
  for (const sy of [-2.09, -1.83]) {
    mb.addGeo(chamferBoxGeo([0, sy, 0.232], [0.65, 0.045, 0.17], 0.008), 'grille_dark');
  }
  mb.addGeo(cylinderGeo([0.15, 0.85, 0.200], [0.15, -1.70, 0.200], 0.011, 0.011, 8), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.13, 0.92, 0.194], [-0.13, -1.15, 0.194], 0.011, 0.011, 8), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.22, 0.95, 0.196], [-0.22, -1.62, 0.196], 0.009, 0.009, 8), 'rim_steel');
  mb.addGeo(cylinderGeo([0.30, -2.14, 0.290], [0.62, -2.12, 0.540], 0.032, 0.028, 10), 'steel_dark');

  // Shallow floor ribs under the pan.
  for (const rx of [-0.50, -0.20, 0.20, 0.50]) {
    mb.addGeo(chamferBoxGeo([rx, -0.15, 0.218], [0.036, 3.30, 0.014], 0.004), 'steel_dark');
  }
  return makeObject('underbody', mb, { origin: [0, 0, 0.30] });
}

export function buildExhaust() {
  const mb = new MeshBuilder();
  const ez = 0.212;
  for (const side of [-1, 1]) {
    const x = side * 0.47;
    mb.addGeo(cylinderGeo([side * 0.325, 1.28, 0.500], [side * 0.33, 1.02, 0.280], 0.031, 0.031, 8), 'rim_steel');
    mb.addGeo(cylinderGeo([side * 0.33, 1.02, 0.280], [side * 0.37, 0.84, ez], 0.031, 0.031, 8), 'rim_steel');
    mb.addGeo(cylinderGeo([side * 0.37, 0.84, ez], [x, -1.56, ez], 0.031, 0.031, 10), 'rim_steel');
    mb.addGeo(cylinderGeo([x, -1.56, ez], [x, -1.62, ez], 0.031, 0.058, 12), 'rim_steel');
    mb.addGeo(cylinderGeo([x, -1.62, ez], [x, -2.04, ez], 0.058, 0.058, 14), 'steel_dark');
    mb.addGeo(cylinderGeo([x, -2.04, ez], [x, -2.10, ez], 0.058, 0.031, 12), 'rim_steel');
    mb.addGeo(cylinderGeo([x, -2.10, ez], [x, -2.18, ez], 0.031, 0.031, 10), 'rim_steel');
    // Short chrome tailpipe tip with a dark bore, ending just past the valance.
    mb.addGeo(cylinderGeo([x, -2.18, ez], [x, -2.365, ez], 0.048, 0.050, 16), 'chrome');
    mb.addGeo(cylinderGeo([x, -2.352, ez], [x, -2.368, ez], 0.037, 0.037, 16), 'grille_dark');
    for (const hy of [-1.72, -1.98]) {
      mb.addGeo(beamGeo([x, hy, ez + 0.050], [x, hy, 0.232], 0.022, 0.012, 0.004), 'rubber');
    }
  }
  return makeObject('exhaust', mb, { origin: [0, -2.3, ez] });
}
