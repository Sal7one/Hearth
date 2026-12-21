import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';

const PI = Math.PI;
const tau = 2 * PI;
const arch = { x: -1.70, y: 0.05, r: 1.53, base: -0.36 };
const vec = (x, y, z) => new THREE.Vector3(x, y, z);

// Baked plaster variation and soft contact shading. All colors and surfaces are procedural.
function plaster() {
  const w = 1024, h = 512;
  const pixels = new Uint8Array(w * h * 4);
  let state = 57;
  for (let row = 0; row < h; row++) {
    const y = 6 * row / (h - 1) - 2;
    for (let col = 0; col < w; col++) {
      const x = 12 * col / (w - 1) - 6;
      const dist = Math.hypot(x - arch.x, Math.max(0, y - arch.y)) - arch.r;
      const shade = 0.20 * Math.exp(-Math.max(dist - 0.1, 0) / 0.085)
        + 0.12 * Math.exp(-Math.abs(y - 0.045) / 0.067)
        + 0.23 * Math.exp(-Math.max(0, Math.abs(x - 2.69) - 0.82) * 12 - Math.abs(y - 0.33) * 9);
      const glow = Math.exp(-2.2 * ((x - 0.4) ** 2 + (y - 0.94) ** 2));
      const sun = THREE.MathUtils.smoothstep(1.34 - y - 0.55 * x, -0.18, 0.15);
      state = (Math.imul(state, 1664525) + 1013904223) >>> 0;
      const fleck = (state / 4294967296 - 0.5) * 6;
      const gain = 1 - shade;
      const i = (row * w + col) * 4;
      pixels[i] = Math.min(255, (235 + 9 * sun + 16 * glow) * gain + fleck);
      pixels[i + 1] = (159 + 22 * sun + 34 * glow) * gain + fleck;
      pixels[i + 2] = (112 + 21 * sun + 21 * glow) * gain + fleck;
      pixels[i + 3] = 255;
    }
  }
  const map = new THREE.DataTexture(pixels, w, h);
  map.colorSpace = THREE.SRGBColorSpace;
  map.magFilter = THREE.LinearFilter;
  map.minFilter = THREE.LinearMipmapLinearFilter;
  map.generateMipmaps = true;
  map.needsUpdate = true;
  return new THREE.MeshStandardMaterial({ map, roughness: 0.96 });
}

function archPath(path, radius) {
  path.moveTo(arch.x - radius, arch.base);
  path.lineTo(arch.x - radius, arch.y);
  path.absarc(arch.x, arch.y, radius, PI, 0, true);
  path.lineTo(arch.x + radius, arch.base);
  return path;
}

/** A miniature café made from batches of static geometry, with a real opening in the plaster. */
export function makeCafe() {
  const root = new THREE.Group();
  root.name = 'La costa';
  const clay = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.83 });
  const glaze = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.27 });
  const brass = new THREE.MeshStandardMaterial({ vertexColors: true, metalness: 0.34, roughness: 0.32 });
  const exterior = new THREE.MeshBasicMaterial({ vertexColors: true, side: THREE.DoubleSide });
  const batches = new Map();
  let depth = 0;
  const light = vec(-0.56, 0.72, 0.42).normalize();
  const normal = new THREE.Vector3();

  // The outdoor layers use wall-plane coordinates for composition. Successive layers
  // sit physically farther away, so they shift at different speeds when orbiting.
  function add(geometry, tint, material = clay) {
    const color = new THREE.Color(tint);
    const { position, normal: normals } = geometry.attributes;
    const values = new Float32Array(position.count * 3);
    if (depth) {
      material = exterior;
      const scale = (4.3 - depth) / 6.3;
      geometry.scale(scale, scale, scale).translate(0, 1.55 * (1 - scale), depth);
    }
    for (let i = 0; i < position.count; i++) {
      const value = depth ? 0.82 + 0.28 * normal.fromBufferAttribute(normals, i).dot(light) : 1;
      values[i * 3] = color.r * value;
      values[i * 3 + 1] = color.g * value;
      values[i * 3 + 2] = color.b * value;
    }
    geometry.setAttribute('color', new THREE.BufferAttribute(values, 3));
    geometry.deleteAttribute('uv');
    if (!geometry.index) {
      geometry.setIndex(Array.from({ length: position.count }, (_, i) => i));
    }
    if (!batches.has(material)) batches.set(material, []);
    batches.get(material).push(geometry);
  }

  function block(x, y, z, w, h, d, color, bevel = 0, material = clay) {
    const mesh = bevel ? new RoundedBoxGeometry(w, h, d, 1, bevel) : new THREE.BoxGeometry(w, h, d);
    add(mesh.translate(x, y, z), color, material);
  }

  function oval(x, y, z, w, h, d, color, tilt = 0, material = clay) {
    const geo = new THREE.SphereGeometry(1, 12, 8).scale(w, h, d).rotateZ(tilt);
    add(geo.translate(x, y, z), color, material);
  }

  function vessel(x, y, z, profile, tint, material = glaze) {
    const points = profile.map(([r, height]) => new THREE.Vector2(r, height));
    add(new THREE.LatheGeometry(points, 40).translate(x, y, z), tint, material);
  }

  function ring(x, y, z, radius, thickness, tint, material = glaze) {
    const geo = new THREE.TorusGeometry(radius, thickness, 6, 40).rotateX(PI / 2);
    add(geo.translate(x, y, z), tint, material);
  }

  function curve(points, radius, tint, material = clay, segments = 16) {
    const path = new THREE.CatmullRomCurve3(points.map(p => vec(...p)));
    add(new THREE.TubeGeometry(path, segments, radius, 7), tint, material);
  }

  function panel(shape, z, color) {
    add(new THREE.ShapeGeometry(shape).translate(0, 0, z), color);
  }

  // The sky wraps around the whole set, including the edges visible on wider screens.
  const sky = new THREE.PlaneGeometry(48, 24, 1, 64).translate(0, -1.1, -12);
  const skyColors = [];
  const blue = new THREE.Color(0x65c6eb);
  const horizon = new THREE.Color(0xfff1cc);
  for (let i = 0; i < sky.attributes.position.count; i++) {
    const a = THREE.MathUtils.smoothstep(sky.attributes.position.getY(i), -1.0, 1.9);
    skyColors.push(...horizon.clone().lerp(blue, Math.sqrt(a)).toArray());
  }
  sky.setAttribute('color', new THREE.Float32BufferAttribute(skyColors, 3));
  root.add(new THREE.Mesh(sky, exterior));

  // Layered islands, gulls and a little lateen sail on the bay.
  depth = -9.2;
  for (const [x, y, size] of [[-2.88, 0.99, 0.30], [-1.33, 1.36, 0.25], [-0.40, 0.86, 0.28]]) {
    for (const [dx, dy, r] of [[-0.7, 0, 0.39], [-0.2, 0.20, 0.51], [0.39, 0.06, 0.38], [0.83, 0, 0.23]]) {
      oval(x + size * dx, y + size * dy, 0, size * r * 1.42, size * r, size * r, 0xfffdf1);
    }
    oval(x, y - size * 0.18, 0.01, size * 1.15, size * 0.17, size * 0.43, 0xfffdf1);
  }
  oval(-2.14, 1.13, -0.20, 0.169, 0.169, 0.07, 0xffe283);
  for (const [x, y] of [[-1.94, 0.93], [-1.78, 1.01]]) {
    curve([[x - 0.056,y + 0.018,0], [x - 0.017,y + 0.015,0], [x,y,0],
      [x + 0.025,y + 0.026,0], [x + 0.055,y + 0.029,0]], 0.005, 0x507c87, clay, 8);
  }
  for (const [x, y, w, h] of [[-3.65,0.50,1.25,0.34],[-2.79,0.43,0.79,0.23],[-0.06,0.44,1.29,0.32]]) {
    oval(x, y, 0, w, h, 0.12, 0x8bd0cf);
  }
  depth = -7.5;
  block(0, -2.0, -0.03, 24, 4.96, 0.045, 0x56cbd2);
  block(0, 0.466, 0, 24, 0.015, 0.024, 0xcaf6ee);
  for (let i = 0; i < 44; i++) {
    oval(-3.2 + (i * 0.7654) % 3.2, 0.43 - (i * 0.153) % 0.62, 0.014,
      0.029 + 0.055 * Math.abs(Math.sin(i * 1.55)), 0.006, 0.01,
      i % 3 === 0 ? 0xebf9e1 : 0x93e4da);
  }
  depth = -5.95;
  const sail = new THREE.Shape();
  sail.moveTo(-1.86, 0.23);
  sail.lineTo(-1.86, 0.49);
  sail.quadraticCurveTo(-1.98, 0.35, -1.99, 0.23);
  panel(sail, 0, 0xfffdee);
  const pennant = new THREE.Shape();
  pennant.moveTo(-1.84, 0.23);
  pennant.lineTo(-1.84, 0.435);
  pennant.lineTo(-1.72, 0.23);
  panel(pennant, 0, 0xff9867);
  oval(-1.85, 0.192, 0, 0.187, 0.026, 0.045, 0x477b87);
  oval(-1.87, 0.157, 0, 0.22, 0.008, 0.035, 0xfff5dc);

  // Warm stucco village on either side of the harbour.
  function house(x, top, width, color, shutters) {
    block(x, top - 0.63, 0, width, 1.26, 0.32, color, 0.022);
    block(x, top + 0.01, 0, width + 0.05, 0.047, 0.37, 0xdc6948, 0.015);
    block(x, top + 0.046, 0, width - 0.022, 0.049, 0.31, 0xf5925a, 0.014);
    block(x - width * 0.23, top + 0.093, -0.02, 0.069, 0.14, 0.089, color, 0.009);
    const n = width < 0.42 ? 1 : 2;
    for (let i = 0; i < n; i++) {
      const px = x + width * ((i + 0.5) / n - 0.5);
      block(px, top - 0.166, 0.164, 0.078, 0.114, 0.031, 0x497980, 0.009);
      for (const s of [-1, 1]) {
        block(px + s * 0.059, top - 0.168, 0.18, 0.034, 0.113, 0.021, shutters);
      }
      block(px, top - 0.226, 0.176, 0.124, 0.022, 0.061, 0xffe4bb);
    }
  }

  depth = -4.93;
  house(-2.63, 0.51, 0.45, 0xffe9c4, 0x419e96);
  house(-0.43, 0.45, 0.56, 0xfff6df, 0x5bad9f);
  house(-2.25, 0.33, 0.28, 0xffc78d, 0xc25a4a);
  house(-0.92, 0.12, 0.41, 0xffdaab, 0x439f97);
  for (const [x, y, h] of [[-2.41,0.33,0.4],[-2.08,0.11,0.3],[-0.76,0.34,0.47],[-0.92,0.19,0.32]]) {
    oval(x, y, 0.22, 0.071, h, 0.079, 0x438d78, -0.025);
    oval(x - 0.022, y + 0.017, 0.252, 0.05, h * 0.89, 0.054, 0x78af77);
  }
  depth = -3.72;
  house(-3.04, 0.67, 0.54, 0xffedcf, 0x309694);
  house(-2.53, 0.15, 0.41, 0xffeecc, 0x2a969a);
  house(-0.29, 0.16, 0.51, 0xffe7c5, 0x45957e);
  for (let i = 0; i < 7; i++) {
    const x = -3.31 + i * 0.092;
    const tint = i % 2 ? 0xffedbd : 0xef754a;
    const geo = new THREE.BoxGeometry(0.092, 0.032, 0.24).rotateX(0.46);
    add(geo.translate(x, 0.329, 0.25), tint);
    oval(x, 0.27, 0.353, 0.046, 0.047, 0.023, tint);
  }
  for (let i = 0; i < 20; i++) {
    oval(-2.84 + (i * 0.157) % 0.78, -0.035 + Math.sin(i * 13) * 0.084, 0.27,
      0.12, 0.147, 0.073, [0x539969, 0x87b761, 0x61a977][i % 3]);
  }
  depth = 0;

  // Full-depth arched reveal, timber sill and two rounded layers of teal moulding.
  const wall = new THREE.Shape();
  wall.moveTo(-12, -4);
  wall.lineTo(-12, 6);
  wall.lineTo(12, 6);
  wall.lineTo(12, -4);
  wall.closePath();
  const opening = archPath(new THREE.Path(), arch.r);
  opening.closePath();
  wall.holes.push(opening);
  const stucco = new THREE.ExtrudeGeometry(wall, { depth: 0.23, bevelEnabled: false, curveSegments: 48 });
  stucco.translate(0, 0, -2.23);
  const { uv, position } = stucco.attributes;
  for (let i = 0; i < uv.count; i++) {
    uv.setXY(i, position.getX(i) / 12 + 0.5, (position.getY(i) + 2) / 6);
  }
  const interior = new THREE.Mesh(stucco, plaster());
  interior.receiveShadow = true;
  root.add(interior);

  function frame(inner, outer, front, thickness, tint) {
    const outline = archPath(new THREE.Shape(), outer);
    outline.lineTo(arch.x + inner, arch.base);
    outline.lineTo(arch.x + inner, arch.y);
    outline.absarc(arch.x, arch.y, inner, 0, PI, false);
    outline.lineTo(arch.x - inner, arch.base);
    outline.closePath();
    const mesh = new THREE.ExtrudeGeometry(outline, {
      depth: thickness, curveSegments: 40, bevelSegments: 3, bevelSize: 0.011, bevelThickness: 0.012
    });
    add(mesh.translate(0, 0, front - thickness), tint);
  }
  frame(1.444, 1.635, -1.96, 0.282, 0x246665);
  frame(1.473, 1.595, -1.922, 0.06, 0x3a9386);
  frame(1.437, 1.456, -1.919, 0.048, 0xe9b363);
  block(arch.x, -0.29, -1.94, 3.49, 0.135, 0.56, 0xa95532, 0.032);
  block(arch.x, -0.23, -1.93, 3.55, 0.085, 0.59, 0xe59b5c, 0.034);

  // Cream-glazed tilework and hand-painted narrow cap.
  for (const [a, b] of [[-11.95, -3.286], [-0.114, 11.95]]) {
    const length = b - a;
    const center = (a + b) * 0.5;
    block(center, -0.584, -1.99, length, 1.19, 0.04, 0xc68054);
    const count = Math.ceil(length / 0.355);
    const w = length / count;
    for (let j = 0; j < count; j++) {
      const x = a + (j + 0.5) * w;
      for (let k = 0; k < 3; k++) {
        block(x, -0.17 - k * 0.355, -1.968, w - 0.008, 0.349, 0.057,
          [0xf8d9af, 0xffdfb6, 0xf8d2a2, 0xffe4bd][(j * (2 * k + 1) + k) % 4],
          0.014, glaze);
      }
    }
    block(center, 0.045, -1.945, length, 0.08, 0.129, 0xb76037, 0.016);
    block(center, 0.055, -1.876, length, 0.018, 0.01, 0xf7bf7a);
  }

  // Pendant with a stepped enamel shade, rolled brass rim and warm opal bulb.
  const px = 0.39, pz = -1.285;
  block(px, 3.12, pz, 0.027, 3.46, 0.027, 0x5c4434);
  vessel(px, 1.18, pz, [[0.06,0.13],[0.066,0.25],[0.053,0.265],[0.035,0.267],[0.033,0.285],[0,0.285]], 0xf1ac57, brass);
  vessel(px, 1.18, pz, [[0.306,0],[0.304,0.022],[0.278,0.047],[0.246,0.081],
    [0.208,0.14],[0.155,0.18],[0.098,0.20],[0.09,0.224],[0,0.224]], 0x287875);
  ring(px, 1.183, pz, 0.304, 0.014, 0xffb84e, brass);
  oval(px, 1.174, pz, 0.293, 0.019, 0.293, 0xffcc6f, 0, exterior);
  oval(px, 1.167, pz, 0.103, 0.084, 0.103, 0xfff8cd, 0, exterior);

  // Walnut ledge with turned objects and a trailing pothos.
  const z = -1.745, y = 0.458;
  block(2.71, 0.40, -1.77, 2.045, 0.115, 0.49, 0xa65930, 0.026);
  block(2.71, 0.447, -1.77, 2.062, 0.028, 0.50, 0xe99e62, 0.012);
  for (const x of [1.918, 3.49]) {
    block(x, 0.238, -1.975, 0.075, 0.25, 0.045, 0x75452d, 0.01);
    curve([[x,0.132,-1.96],[x,0.184,-1.80],[x,0.321,-1.715],[x,0.35,-1.693]], 0.018, 0xc97d36, brass);
  }
  const jug = 2.025;
  vessel(jug,y,z,[[0.113,0],[0.119,0.031],[0.147,0.066],[0.177,0.145],[0.172,0.226],
    [0.144,0.29],[0.103,0.331],[0.088,0.361],[0.077,0.442],[0.084,0.472],[0.055,0.472],
    [0.048,0.395],[0,0.345]], 0xc05735, clay);
  curve([[jug + 0.07,y + 0.415,z],[jug + 0.16,y + 0.401,z],[jug + 0.212,y + 0.327,z],
    [jug + 0.20,y + 0.239,z],[jug + 0.158,y + 0.199,z]], 0.027, 0xc05735);
  ring(jug,y + 0.468,z,0.078,0.014,0xf6c580);
  ring(jug,y + 0.175,z,0.175,0.011,0xffdeaf);
  ring(jug,y + 0.215,z,0.171,0.009,0xffdeaf);
  for (let i = 0; i < 14; i++) {
    const a = i * tau / 14;
    oval(jug + 0.164 * Math.sin(a), y + 0.252, z + 0.164 * Math.cos(a),
      0.014,0.014,0.014,0xffdeaf);
  }
  for (let i = 0; i < 4; i++) {
    const top = y + 0.036 * i;
    const x = 2.555 + Math.sin(i * 3) * 0.011;
    vessel(x,top,z,[[0,0],[0.133,0],[0.149,0.013],[0.20,0.039],[0.206,0.059],[0.13,0.044],[0,0.042]],
      i === 1 ? 0x70a89e : 0xffe4ba);
    ring(x,top + 0.055,z,0.20,0.008,0xf0af54);
  }
  vessel(2.562,y + 0.148,z,[[0,0],[0.066,0],[0.081,0.023],[0.116,0.08],[0.12,0.182],
    [0.101,0.182],[0.085,0.07],[0,0.052]],0xffdfa1);
  curve([[2.668,0.755,z],[2.741,0.755,z],[2.738,0.668,z],[2.656,0.658,z]],0.016,0xffdfa1,glaze);

  const pot = 3.182;
  vessel(pot, y, z, [[0,0],[0.139,0],[0.152,0.027],[0.181,0.129],[0.195,0.279],[0.188,0.305],
    [0.16,0.303],[0.158,0.25],[0,0.23]],0x277e76);
  ring(pot,y + 0.29,z,0.19,0.016,0x5baca0);
  oval(pot,y + 0.266,z,0.178,0.027,0.171,0x593826);
  const leafColors = [0x296f4f,0x59984a,0x8db957,0x398459,0x6bad68];
  for (let i = 0; i < 16; i++) {
    const a = 2.40 * i;
    const h = 0.848 + 0.325 * ((i * 7) % 16) / 16;
    const x = pot + 0.188 * Math.sin(a), dz = z + 0.143 * Math.cos(a);
    curve([[pot,0.715,z],[x * 0.55 + pot * 0.45,h - 0.05,dz],[x,h,dz]],0.007,0x4e8844,clay,5);
    oval(x, h, dz,0.078,0.155,0.047,leafColors[i % 5], -Math.sin(a) * 1.14);
  }
  for (const [x, length, side] of [[3.091, 0.41, -1], [3.366, 0.71, 1]]) {
    curve([[pot,0.757,z],[x,0.863,z + 0.103],[x + side * 0.09,0.704,-1.462],
      [x,0.758 - length,-1.45]],0.009,0x4d854e);
    for (let i = 0; i < length / 0.069; i++) {
      const s = i % 2 ? -1 : 1;
      const dx = side * 0.085 * (1 - i * 0.069 / length);
      oval(x + dx + s * 0.04, 0.733 - i * 0.067,-1.454,0.048,0.079,0.026,
        leafColors[(i + 1) % 5], s * 0.808);
    }
  }

  for (const [material, parts] of batches) {
    const mesh = new THREE.Mesh(mergeGeometries(parts), material);
    mesh.castShadow = mesh.receiveShadow = material !== exterior;
    root.add(mesh);
    parts.forEach(g => g.dispose());
  }
  return root;
}
