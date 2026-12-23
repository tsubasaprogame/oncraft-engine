// Mid-rear engine, front cooling pack, underbody running gear and exhaust for
// the Scorpione RS.
import {
  V, MeshBuilder, makeObject, chamferBoxGeo, cylinderGeo, beamGeo, eulerMat,
} from 'lib.js';

export function buildEngine() {
  const mb = new MeshBuilder();

  // -------------------------------------------------- mid-rear engine ------
  // Longitudinal inline-four under the louvered engine cover (bay y -1.86..-1.34).
  const cy = -1.58;
  mb.addGeo(chamferBoxGeo([0, cy, 0.575], [0.34, 0.50, 0.23], 0.032), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, cy, 0.445], [0.24, 0.40, 0.08], 0.022), 'steel_dark');
  // Cylinder head and livery-coloured cam cover, kept below the lid underside.
  mb.addGeo(chamferBoxGeo([0, cy, 0.712], [0.27, 0.46, 0.075], 0.022), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, cy, 0.763], [0.215, 0.435, 0.055], 0.018), 'paint_secondary');
  for (const rx of [-0.070, 0.070]) {
    mb.addGeo(chamferBoxGeo([rx, cy, 0.794], [0.024, 0.38, 0.018], 0.006), 'chrome');
  }
  // Twin-cam front cover and rear accessory pulleys toward the transaxle.
  mb.addGeo(chamferBoxGeo([0, cy + 0.265, 0.700], [0.26, 0.035, 0.150], 0.014), 'steel_dark');
  mb.addGeo(cylinderGeo([0, cy - 0.265, 0.700], [0, cy - 0.310, 0.700], 0.068, 0.062, 16), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.17, cy - 0.265, 0.640], [-0.17, cy - 0.300, 0.640], 0.052, 0.048, 14), 'steel_dark');

  // Roots-type supercharger on the left flank, driven by a belt from the block.
  mb.addGeo(chamferBoxGeo([-0.235, cy + 0.02, 0.690], [0.135, 0.330, 0.120], 0.022), 'steel_dark');
  for (const y of [-0.10, 0.0, 0.10]) {
    mb.addGeo(chamferBoxGeo([-0.235, cy + 0.02 + y, 0.690], [0.150, 0.018, 0.132], 0.006), 'rim_steel');
  }
  mb.addGeo(cylinderGeo([-0.235, cy + 0.185, 0.715], [-0.235, cy + 0.245, 0.715], 0.062, 0.056, 16), 'rim_steel');
  mb.addGeo(beamGeo([-0.235, cy + 0.235, 0.690], [-0.235, cy + 0.235, 0.590], 0.030, 0.012, 0.004), 'rubber');
  mb.addGeo(beamGeo([-0.235, cy + 0.235, 0.590], [0.0, cy + 0.265, 0.640], 0.030, 0.012, 0.004), 'rubber');

  // Intake plenum and four runners into the head (right-hand side).
  mb.addGeo(cylinderGeo([0.175, cy - 0.18, 0.765], [0.175, cy + 0.19, 0.765], 0.052, 0.056, 14), 'paint_secondary');
  for (let i = 0; i < 4; i++) {
    const py = cy - 0.165 + i * 0.110;
    mb.addGeo(beamGeo([0.175, py, 0.765], [0.060, py, 0.790], 0.028, 0.024, 0.008), 'rim_steel');
  }
  mb.addGeo(cylinderGeo([0.175, cy - 0.18, 0.765], [0.175, cy - 0.245, 0.765], 0.036, 0.032, 12), 'steel_dark');

  // Exhaust headers: four pipes per bank sweeping down to a rear collector.
  for (const side of [-1, 1]) {
    for (let i = 0; i < 4; i++) {
      const py = cy - 0.165 + i * 0.110;
      mb.addGeo(cylinderGeo([side * 0.215, py, 0.665], [side * 0.295, cy - 0.230, 0.470], 0.024, 0.027, 8), 'rim_steel');
    }
    mb.addGeo(cylinderGeo([side * 0.295, cy - 0.230, 0.470], [side * 0.330, -2.020, 0.320], 0.034, 0.034, 10), 'rim_steel');
  }
  // Engine mounts to the chassis rails.
  for (const side of [-1, 1]) {
    mb.addGeo(chamferBoxGeo([side * 0.30, cy + 0.10, 0.520], [0.10, 0.12, 0.10], 0.02), 'steel_dark');
  }

  // ------------------------------------------------ front cooling pack -----
  // Radiator, shroud and fan under the low wedge hood (bay y 0.70..1.86),
  // kept below the sloping hood underside at the nose.
  mb.addGeo(chamferBoxGeo([0, 1.740, 0.436], [0.82, 0.050, 0.184], 0.012), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, 1.740, 0.546], [0.84, 0.060, 0.034], 0.010), 'rim_steel');
  mb.addGeo(chamferBoxGeo([0, 1.740, 0.328], [0.84, 0.060, 0.034], 0.010), 'rim_steel');
  mb.addGeo(cylinderGeo([0, 1.680, 0.438], [0, 1.704, 0.438], 0.132, 0.128, 18, false), 'rim_steel');
  for (let i = 0; i < 4; i++) {
    const ang = i * Math.PI / 2 + 0.35;
    mb.addGeo(chamferBoxGeo(
      [Math.sin(ang) * 0.070, 1.670, 0.438 + Math.cos(ang) * 0.070],
      [0.042, 0.014, 0.115], 0.006, eulerMat(0, ang, 0),
    ), 'steel_dark');
  }
  mb.addGeo(cylinderGeo([0, 1.640, 0.438], [0, 1.688, 0.438], 0.032, 0.032, 12), 'rim_steel');
  // Coolant hoses run back toward the engine along the tunnel edge.
  mb.addGeo(beamGeo([0.24, 1.712, 0.545], [0.20, 1.250, 0.470], 0.042, 0.042, 0.016), 'rubber');
  mb.addGeo(beamGeo([0.20, 1.250, 0.470], [0.18, 0.760, 0.500], 0.042, 0.042, 0.016), 'rubber');
  mb.addGeo(beamGeo([-0.18, 1.712, 0.400], [-0.15, 1.260, 0.400], 0.038, 0.038, 0.014), 'rubber');

  // Battery and brake servo on the firewall side of the front bay.
  mb.addGeo(chamferBoxGeo([0.42, 1.720, 0.440], [0.22, 0.19, 0.150], 0.020), 'grille_dark');
  mb.addGeo(chamferBoxGeo([0.42, 1.720, 0.522], [0.20, 0.17, 0.016], 0.006), 'steel_dark');
  for (const bx of [0.34, 0.50]) {
    mb.addGeo(cylinderGeo([bx, 1.720, 0.530], [bx, 1.720, 0.552], 0.015, 0.013, 8), 'chrome');
  }
  mb.addGeo(cylinderGeo([-0.36, 0.760, 0.560], [-0.36, 0.860, 0.560], 0.095, 0.095, 18), 'steel_dark');
  mb.addGeo(cylinderGeo([-0.36, 0.860, 0.560], [-0.36, 1.000, 0.568], 0.040, 0.040, 12), 'rim_steel');
  mb.addGeo(chamferBoxGeo([-0.36, 0.930, 0.625], [0.085, 0.120, 0.055], 0.014), 'chrome');

  return makeObject('engine', mb, { origin: [0, -1.55, 0.54] });
}

export function buildUnderbody() {
  const mb = new MeshBuilder();

  // Transaxle between the rear engine and the rear axle, with differential.
  mb.addGeo(chamferBoxGeo([0, -1.330, 0.335], [0.28, 0.30, 0.20], 0.035), 'steel_dark');
  mb.addGeo(cylinderGeo([0, -1.260, 0.335], [0, -1.480, 0.335], 0.142, 0.128, 14), 'steel_dark');
  mb.addGeo(cylinderGeo([-0.72, -1.260, 0.335], [0.72, -1.260, 0.335], 0.042, 0.042, 10), 'steel_dark');
  for (const side of [-1, 1]) {
    mb.addGeo(cylinderGeo([side * 0.660, -1.260, 0.335], [side * 0.725, -1.260, 0.335], 0.095, 0.090, 14), 'steel_dark');
  }
  // Short prop shaft and rear crossmember.
  mb.addGeo(cylinderGeo([0, -1.130, 0.318], [0, -1.030, 0.300], 0.036, 0.036, 10), 'rim_steel');
  mb.addGeo(chamferBoxGeo([0, -1.000, 0.226], [1.08, 0.12, 0.08], 0.016), 'steel_dark');

  // Front subframe, steering rack, lower arms and sway bar.
  mb.addGeo(chamferBoxGeo([0, 0.930, 0.212], [1.14, 0.14, 0.10], 0.02), 'steel_dark');
  mb.addGeo(chamferBoxGeo([0, 1.560, 0.206], [1.00, 0.10, 0.08], 0.016), 'steel_dark');
  mb.addGeo(cylinderGeo([-0.70, 1.040, 0.204], [0.70, 1.040, 0.204], 0.024, 0.024, 10), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.60, 1.200, 0.214], [0.60, 1.200, 0.214], 0.026, 0.026, 10), 'steel_dark');
  for (const side of [-1, 1]) {
    mb.addGeo(beamGeo([side * 0.34, 0.990, 0.208], [side * 0.67, 1.240, 0.240], 0.085, 0.050, 0.014), 'steel_dark');
    mb.addGeo(beamGeo([side * 0.40, 1.500, 0.206], [side * 0.66, 1.290, 0.230], 0.070, 0.045, 0.014), 'steel_dark');
    mb.addGeo(beamGeo([side * 0.56, 1.200, 0.218], [side * 0.70, 1.240, 0.270], 0.030, 0.026, 0.008), 'rim_steel');
  }

  // Front coil-over struts and rear dampers/springs.
  for (const side of [-1, 1]) {
    mb.addGeo(cylinderGeo([side * 0.56, 1.220, 0.196], [side * 0.56, 1.220, 0.610], 0.055, 0.050, 12), 'steel_dark');
    mb.addGeo(cylinderGeo([side * 0.56, 1.220, 0.330], [side * 0.56, 1.220, 0.460], 0.074, 0.074, 12), 'rim_steel');
    mb.addGeo(cylinderGeo([side * 0.58, -1.390, 0.190], [side * 0.54, -1.230, 0.640], 0.040, 0.036, 10), 'steel_dark');
    mb.addGeo(cylinderGeo([side * 0.565, -1.320, 0.300], [side * 0.548, -1.265, 0.560], 0.068, 0.068, 12), 'rim_steel');
  }

  // Flat fuel cell under the floor, with straps and feed lines.
  mb.addGeo(chamferBoxGeo([0, -0.350, 0.212], [0.62, 0.72, 0.115], 0.028), 'steel_dark');
  for (const sy of [-0.590, -0.110]) {
    mb.addGeo(chamferBoxGeo([0, sy, 0.214], [0.65, 0.045, 0.135], 0.008), 'grille_dark');
  }
  mb.addGeo(cylinderGeo([0.14, 0.70, 0.195], [0.14, -1.40, 0.195], 0.011, 0.011, 8), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.12, 0.82, 0.190], [-0.12, -1.10, 0.190], 0.011, 0.011, 8), 'rim_steel');
  mb.addGeo(cylinderGeo([-0.20, 0.86, 0.192], [-0.20, -0.36, 0.192], 0.009, 0.009, 8), 'rim_steel');

  // Shallow floor ribs under the pan.
  for (const rx of [-0.50, -0.20, 0.20, 0.50]) {
    mb.addGeo(chamferBoxGeo([rx, -0.10, 0.218], [0.036, 3.20, 0.014], 0.004), 'steel_dark');
  }
  return makeObject('underbody', mb, { origin: [0, 0, 0.30] });
}

export function buildExhaust() {
  const mb = new MeshBuilder();
  const ez = 0.238;
  for (const side of [-1, 1]) {
    const x = side * 0.42;
    // Header collector down-pipe running under the rear deck to the silencer.
    mb.addGeo(cylinderGeo([side * 0.330, -2.020, 0.320], [x, -2.060, ez], 0.034, 0.034, 10), 'rim_steel');
    mb.addGeo(cylinderGeo([x, -2.060, ez], [x, -1.940, ez], 0.034, 0.056, 12), 'rim_steel');
    mb.addGeo(cylinderGeo([x, -1.940, ez], [x, -1.760, ez], 0.056, 0.056, 14), 'steel_dark');
    mb.addGeo(cylinderGeo([x, -1.760, ez], [x, -1.680, ez], 0.056, 0.034, 12), 'rim_steel');
    // Chrome tailpipe tip with a dark bore, ending just past the valance.
    mb.addGeo(cylinderGeo([x, -2.060, ez], [x, -2.105, ez], 0.046, 0.048, 16), 'chrome');
    mb.addGeo(cylinderGeo([x, -2.094, ez], [x, -2.108, ez], 0.036, 0.036, 16), 'grille_dark');
    for (const hy of [-1.82, -1.96]) {
      mb.addGeo(beamGeo([x, hy, ez + 0.048], [x, hy, 0.268], 0.022, 0.012, 0.004), 'rubber');
    }
  }
  return makeObject('exhaust', mb, { origin: [0, -2.0, ez] });
}
