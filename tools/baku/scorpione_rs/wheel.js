// Mid-poly alloy wheel for the Scorpione RS: shared wheel.glb for all four
// corners. Axis along X, centre at origin, radius DIM.wheelRadius, width
// DIM.wheelWidth (all X offsets scale with the width).
import {
  MeshBuilder, makeObject, revolveXGeo, cylinderGeo, chamferBoxGeo, eulerMat,
  loftRingsGeo, smoothByAngle,
} from 'lib.js';
import { DIM } from 'design.js';

// Tapered prism spoke: radial direction at `angle` (around X, measured from +Y),
// tangential width w0 at r0 and w1 at r1, extruded in X between x0 and x1.
function spokeGeo(angle, r0, r1, w0, w1, x0, x1) {
  const ca = Math.cos(angle), sa = Math.sin(angle);
  const ring = (x) => {
    const corners = [[r0, -w0 / 2], [r1, -w1 / 2], [r1, w1 / 2], [r0, w0 / 2]];
    return corners.map(([r, t]) => [x, r * ca - t * sa, r * sa + t * ca]);
  };
  return loftRingsGeo([ring(x0), ring(x1)], true, true);
}

export function buildWheel({ name = 'wheel', segments = 36 } = {}) {
  const R = DIM.wheelRadius;
  const s = DIM.wheelWidth / 0.27;
  const mb = new MeshBuilder();

  // --- tire: revolved cross-section with rounded shoulders and three grooves ---
  const rubberProfile = [
    [-0.120, 0.214], [-0.131, 0.234], [-0.135, 0.258], [-0.135, 0.286],
    [-0.128, 0.310], [-0.114, 0.327], [-0.094, 0.334], [-0.080, 0.335],
    [-0.074, 0.327], [-0.056, 0.327], [-0.052, 0.335], [-0.022, 0.335],
    [-0.017, 0.326], [0.017, 0.326], [0.022, 0.335], [0.052, 0.335],
    [0.056, 0.327], [0.074, 0.327], [0.080, 0.335], [0.094, 0.334],
    [0.114, 0.327], [0.128, 0.310], [0.135, 0.286], [0.135, 0.258],
    [0.131, 0.234], [0.120, 0.214],
  ].map(([x, r]) => [x * s, r * (R / 0.335)]);
  mb.addGeo(revolveXGeo(rubberProfile, segments), 'rubber');

  // --- alloy rim barrel with lips ---
  const rimProfile = [
    [-0.100, 0.204], [0.100, 0.204], [0.112, 0.213], [0.113, 0.224],
    [0.103, 0.232], [0.070, 0.232], [0.062, 0.222], [-0.062, 0.222],
    [-0.070, 0.232], [-0.103, 0.232], [-0.113, 0.224], [-0.112, 0.213],
  ].map(([x, r]) => [x * s, r * (R / 0.335)]);
  mb.addGeo(revolveXGeo(rimProfile, 32), 'rim_steel');

  // --- brake disc + hat + caliper ---
  mb.addGeo(cylinderGeo([-0.015 * s, 0, 0], [0.015 * s, 0, 0], 0.172, 0.172, 24), 'brake_disc');
  mb.addGeo(cylinderGeo([-0.024 * s, 0, 0], [0.024 * s, 0, 0], 0.076, 0.076, 18), 'steel_dark');
  const calAng = 150 * Math.PI / 180;
  const calR = 0.140;
  mb.addGeo(
    chamferBoxGeo(
      [0, Math.cos(calAng) * calR, Math.sin(calAng) * calR],
      [0.082 * s, 0.095, 0.088], 0.018, eulerMat(calAng, 0, 0),
    ),
    'caliper',
  );

  // --- twin-side 5-spoke star, hub, centre cap and lug nuts ---
  for (const side of [-1, 1]) {
    const xIn = (side > 0 ? 0.062 : -0.108) * s;
    const xOut = (side > 0 ? 0.108 : -0.062) * s;
    for (let i = 0; i < 5; i++) {
      const ang = (90 + i * 72) * Math.PI / 180;
      mb.addGeo(spokeGeo(ang, 0.048, 0.208, 0.078, 0.050, xIn, xOut), 'rim_steel');
      // Slimmer bright face ridge on each spoke.
      const ang2 = ang + 0.09;
      const xr0 = (side > 0 ? 0.104 : -0.116) * s;
      const xr1 = (side > 0 ? 0.116 : -0.104) * s;
      mb.addGeo(spokeGeo(ang2, 0.070, 0.195, 0.024, 0.016, xr0, xr1), 'chrome');
    }
    const hp0 = side > 0 ? [0.052 * s, 0, 0] : [-0.110 * s, 0, 0];
    const hp1 = side > 0 ? [0.110 * s, 0, 0] : [-0.052 * s, 0, 0];
    mb.addGeo(cylinderGeo(hp0, hp1, 0.084, 0.064, 18), 'steel_dark');
    mb.addGeo(cylinderGeo(
      side > 0 ? [0.108 * s, 0, 0] : [-0.128 * s, 0, 0],
      side > 0 ? [0.128 * s, 0, 0] : [-0.108 * s, 0, 0],
      0.030, 0.026, 12,
    ), 'chrome');
    for (let i = 0; i < 5; i++) {
      const ang = (36 + i * 72) * Math.PI / 180;
      const y = Math.cos(ang) * 0.058, z = Math.sin(ang) * 0.058;
      const lx0 = (side > 0 ? 0.092 : -0.126) * s;
      const lx1 = (side > 0 ? 0.126 : -0.092) * s;
      mb.addGeo(cylinderGeo([lx0, y, z], [lx1, y, z], 0.0145, 0.0125, 6), 'chrome');
    }
  }

  const ob = makeObject(name, mb, { origin: [0, 0, 0] });
  smoothByAngle([ob], 36);
  return ob;
}
