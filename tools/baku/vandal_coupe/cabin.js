// Greenhouse frame and glazing for the Vandal Coupe.
import {
  V, clamp, lerp, MeshBuilder, makeObject, panelGeo, roundedRectProfile, sweepProfileGeo,
  gridSurfaceGeo, plateGeo,
} from 'lib.js';
import { topSurfaceZ } from 'design.js';
import {
  ROOF_X, ROOF_Y0, ROOF_Y1, RAIL_X, RAIL_HW, RAIL_HZ, roofSurface, railBottomZ, railCenterZ,
  wsPoint, WS_N, WS_Y1,
  rgPoint, RG_N, RG_XB,
  SILL_Z, sideGlassPoint, shoulderTopZ, curvedBeamGeo, headerGeo, glassGrid, addCracks,
} from 'surfaces.js';

function edgeU(side) { return side < 0 ? 0 : 1; }

function buildRailsAndHeaders(mb) {
  for (const side of [-1, 1]) {
    // Slim roof side rail: rolled beam following the roof edge.
    const frames = [];
    const n = 16;
    for (let k = 0; k <= n; k++) {
      const y = ROOF_Y0 + (ROOF_Y1 - ROOF_Y0) * (k / n);
      frames.push({ o: [side * RAIL_X, y, railCenterZ(y)], u: [1, 0, 0], v: [0, 0, 1] });
    }
    mb.addGeo(
      sweepProfileGeo(roundedRectProfile(-RAIL_HW, RAIL_HW, -RAIL_HZ, RAIL_HZ, 0.010), frames, false),
      'paint_primary',
    );

    // A pillar: slim beam along the windshield edge, seated in the cowl and
    // blending into the roof rail at the top.
    const aPts = [];
    const e0 = wsPoint(edgeU(side), 0);
    aPts.push([e0[0] + side * 0.014, 0.798, 0.850]);
    for (let k = 0; k <= 9; k++) {
      const t = k / 9;
      const edge = wsPoint(edgeU(side), t);
      aPts.push([edge[0] + side * 0.010, edge[1] - 0.003, edge[2]]);
    }
    aPts.push([side * (RAIL_X + 0.004), 0.244, railCenterZ(0.244)]);
    mb.addGeo(curvedBeamGeo(aPts, 0.048, 0.054, 0.012), 'paint_primary');

    // B pillar: slim dark upright between door and quarter glass.
    const bFrames = [];
    for (let k = 0; k <= 6; k++) {
      const v = k / 6;
      const p = sideGlassPoint(side, 'door', 1, v);
      bFrames.push({ o: [p[0] + side * 0.004, p[1], p[2]], u: [0, 1, 0], v: [1, 0, 0] });
    }
    const b0 = bFrames[0].o, b1 = bFrames[6].o;
    bFrames.unshift({ o: [b0[0], b0[1] + 0.004, SILL_Z - 0.030], u: [0, 1, 0], v: [1, 0, 0] });
    bFrames.push({ o: [b1[0] - side * 0.004, -0.150, railCenterZ(-0.150)], u: [0, 1, 0], v: [1, 0, 0] });
    mb.addGeo(
      sweepProfileGeo(roundedRectProfile(-0.023, 0.023, -0.009, 0.009, 0.005), bFrames, false),
      'grille_dark',
    );

    // Fastback C-pillar sail panel filling between the quarter glass and the
    // rear glass, flush with the body shoulder and tucked under the roof.
    const sU = edgeU(side);
    const cGeo = panelGeo(10, 16, (u, v) => {
      const outer = sideGlassPoint(side, 'quarter', 1, v);
      const inner = rgPoint(sU, v);
      const blend = Math.sin(Math.PI * u);
      const env = Math.sin(Math.PI * clamp(v * 0.88 + 0.06, 0, 1));
      const x = lerp(outer[0], inner[0], u) + side * 0.009 * blend * env;
      const y = lerp(outer[1], inner[1], u);
      let z = lerp(outer[2], inner[2], u) + 0.005 * blend * env;
      // Keep the sail base seated on top of the shoulder so it never dips into
      // the shell and leaves a jagged intersection line on the rear deck.
      z = Math.max(z, shoulderTopZ(y, Math.abs(x)) + 0.0025);
      return [x, y, z];
    }, [-side * 0.042, 0, 0]);
    mb.addGeo(cGeo, 'paint_primary');

    // Slim rubber seals along both glass edges of the C pillar.
    const sealOuter = [], sealInner = [];
    for (let k = 0; k <= 10; k++) {
      const v = k / 10;
      const po = sideGlassPoint(side, 'quarter', 1, v);
      const pi = rgPoint(sU, v);
      const zo = Math.max(po[2], shoulderTopZ(po[1], Math.abs(po[0])) + 0.004);
      const zi = Math.max(pi[2], shoulderTopZ(pi[1], Math.abs(pi[0])) + 0.004);
      sealOuter.push([po[0] + side * 0.003, po[1], zo]);
      sealInner.push([pi[0] + side * 0.003, pi[1], zi]);
    }
    mb.addGeo(curvedBeamGeo(sealOuter, 0.014, 0.014, 0.004), 'grille_dark');
    mb.addGeo(curvedBeamGeo(sealInner, 0.013, 0.013, 0.004), 'grille_dark');
  }
  // Windshield and rear headers that cap the roof and seal the glass tops.
  mb.addGeo(
    headerGeo(0.238, 0.019, 0.022, (x) => roofSurface(x, 0.238) - 0.016, 0.009, 18, 0.632),
    'paint_primary',
  );
  mb.addGeo(
    headerGeo(-0.538, 0.018, 0.022, (x) => roofSurface(x, -0.538) - 0.016, 0.009, 18, 0.628),
    'paint_primary',
  );
}

export function buildCabinFrame() {
  const mb = new MeshBuilder();
  buildRailsAndHeaders(mb);
  return makeObject('cabin_frame', mb, { origin: [0, -0.15, 1.02] });
}

// Sheet of glass with optional skipped cells (for broken panes), front + back.
function brokenPaneGeo(nu, nv, fn, skipFn, offsetVec) {
  const g = glassGrid(nu, nv, fn, skipFn);
  const n = g.verts.length;
  const verts = [...g.verts];
  for (const p of g.verts) verts.push([p[0] + offsetVec[0], p[1] + offsetVec[1], p[2] + offsetVec[2]]);
  const faces = [];
  const faceSmooth = [];
  for (const f of g.faces) {
    faces.push(f);
    faceSmooth.push(true);
  }
  for (const f of g.faces) {
    faces.push([...f].reverse().map((i) => i + n));
    faceSmooth.push(true);
  }
  return { verts, faces, faceSmooth };
}

export function buildGlass(damaged) {
  const out = {};

  // Windshield.
  {
    const mb = new MeshBuilder();
    mb.addGeo(
      panelGeo(18, 12, (u, v) => wsPoint(u, v), [0, -WS_N[1] * 0.012, -WS_N[2] * 0.012]),
      'glass_dark',
    );
    if (damaged) {
      addCracks(mb, wsPoint, 0.30, 0.32, [
        [0.25, 0.34, 4, 0.16], [1.15, 0.24, 3, 0.15], [2.1, 0.30, 4, 0.18],
        [3.1, 0.22, 3, 0.16], [4.2, 0.28, 3, 0.15], [5.25, 0.20, 3, 0.14],
      ], [WS_N[0] * 0.005, WS_N[1] * 0.005, WS_N[2] * 0.005], 'rim_steel');
      addCracks(mb, wsPoint, 0.72, 0.58, [
        [0.6, 0.22, 3, 0.14], [2.4, 0.18, 3, 0.12], [4.0, 0.20, 3, 0.15],
      ], [WS_N[0] * 0.005, WS_N[1] * 0.005, WS_N[2] * 0.005], 'rim_steel');
    }
    out.glass_windshield = makeObject('glass_windshield', mb, { origin: [0, 0.52, 1.08] });
  }

  // Rear glass.
  {
    const mb = new MeshBuilder();
    mb.addGeo(
      panelGeo(16, 12, (u, v) => rgPoint(u, v), [0, -RG_N[1] * 0.012, -RG_N[2] * 0.012]),
      'glass_dark',
    );
    if (damaged) {
      addCracks(mb, rgPoint, 0.62, 0.62, [
        [0.35, 0.36, 4, 0.16], [1.4, 0.26, 3, 0.15], [2.4, 0.30, 4, 0.16],
        [3.5, 0.24, 3, 0.14], [4.6, 0.32, 3, 0.16], [5.5, 0.22, 3, 0.14],
      ], [RG_N[0] * 0.005, RG_N[1] * 0.005, RG_N[2] * 0.005], 'rim_steel');
    }
    out.glass_rear = makeObject('glass_rear', mb, { origin: [0, -0.88, 1.08] });
  }

  // Side glass: door pane + rear quarter pane.
  for (const side of [-1, 1]) {
    const name = side < 0 ? 'glass_side_l' : 'glass_side_r';
    const mb = new MeshBuilder();
    const doorOff = [-side * 0.010, 0, 0];
    const doorFn = (u, v) => sideGlassPoint(side, 'door', u, v);
    const qFn = (u, v) => sideGlassPoint(side, 'quarter', u, v);

    if (side < 0 && damaged) {
      // Driver door glass shattered: small remnants resting inside the cabin.
      for (const [sx, sy, sz, rot] of [
        [-0.50, 0.30, 0.312, 0.4], [-0.42, 0.14, 0.318, 1.3], [-0.34, 0.40, 0.316, 2.1],
        [-0.36, -0.02, 0.945, 0.8], [-0.28, -0.10, 0.940, 2.4],
      ]) {
        const c = Math.cos(rot), s = Math.sin(rot);
        const pts = [[-0.055, -0.04], [0.060, -0.015], [0.015, 0.055], [-0.035, 0.035]].map(([dx, dy]) => [
          sx + dx * c - dy * s, sy + dx * s + dy * c, sz,
        ]);
        mb.addGeo(plateGeo(pts, 0.004), 'glass_dark');
      }
      // Ragged corner still held in the quarter glass front edge.
      mb.addGeo(panelGeo(8, 8, qFn, [-side * 0.010, 0, 0]), 'glass_dark');
    } else {
      mb.addGeo(panelGeo(10, 8, doorFn, doorOff), 'glass_dark');
      mb.addGeo(panelGeo(8, 8, qFn, [-side * 0.010, 0, 0]), 'glass_dark');
    }

    if (damaged) {
      const outOff = [side * 0.005, 0, 0];
      addCracks(mb, qFn, 0.42, 0.45, [
        [0.35, 0.38, 3, 0.16], [1.5, 0.26, 3, 0.15], [2.6, 0.34, 4, 0.17],
        [3.8, 0.24, 3, 0.14], [5.0, 0.30, 3, 0.15],
      ], outOff, 'rim_steel');
      if (side > 0) {
        addCracks(mb, doorFn, 0.45, 0.52, [
          [0.5, 0.32, 3, 0.15], [1.8, 0.28, 3, 0.14], [3.0, 0.34, 4, 0.16],
          [4.2, 0.24, 3, 0.14], [5.4, 0.22, 3, 0.14],
        ], outOff, 'rim_steel');
      }
    }
    out[name] = makeObject(name, mb, { origin: [side * 0.72, -0.1, 1.06] });
  }
  return out;
}
