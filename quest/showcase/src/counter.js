import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';

const { sin, cos, PI, pow, exp } = Math;
const tau = 2 * PI;
const vec = (x, y, z) => new THREE.Vector3(x, y, z);

function texture(w, h, paint) {
  const pixels = new Uint8Array(4 * w * h);
  let state = 41;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      state = (Math.imul(state, 1664525) + 1013904223) >>> 0;
      const i = 4 * (y * w + x);
      paint(pixels, i, x / w, y / h, state / 4294967296 - .5);
    }
  }
  const map = new THREE.DataTexture(pixels, w, h);
  map.colorSpace = THREE.SRGBColorSpace;
  map.magFilter = THREE.LinearFilter;
  map.minFilter = THREE.LinearMipmapLinearFilter;
  map.generateMipmaps = true;
  map.anisotropy = 4;
  map.needsUpdate = true;
  return map;
}

function wood() {
  const map = texture(1024, 512, (p, i, u, v, n) => {
    const k = Math.floor(v * 5);
    const t = v * 5 - k;
    const bend = .45 * sin(14 * u + k * 3) + .31 * sin(25 * u + 14 * v);
    const fibre = v * 280 + 1.4 * bend + 1.3 * sin(16 * v + u * 7);
    const grain = 2 * sin(fibre) + 2.3 * sin(fibre * .57) - 8 * pow(.5 + .5 * sin(fibre * 1.5), 7);
    const seam = -27 * exp(-t * 80) + 8 * exp(-(1 - t) * 61);
    const gain = grain + seam + 5 * sin(k * 2.6) + 5 * n;
    p[i] = 224 + .73 * gain;
    p[i + 1] = 159 + gain;
    p[i + 2] = 98 + gain;
    p[i + 3] = 255;
  });
  const geo = new RoundedBoxGeometry(11, .17, 2.62, 2, .04);
  const { position, uv } = geo.attributes;
  for (let i = 0; i < position.count; i++) {
    uv.setXY(i, position.getX(i) / 11 + .5, position.getZ(i) / 2.62 + .5);
  }
  const mesh = new THREE.Mesh(geo, new THREE.MeshStandardMaterial({ map, roughness: .68 }));
  mesh.position.set(0, -.085, 1.09);
  mesh.receiveShadow = true;
  return mesh;
}

function gingham() {
  const map = texture(128, 128, (p, i, u, v, n) => {
    const warp = u < .5 ? .44 : 0;
    const weft = v < .5 ? .46 : 0;
    const density = warp + weft - warp * weft * .4;
    const weave = (Math.floor(128 * u) + Math.floor(128 * v)) % 2;
    const gain = n * 13 + weave * 4;
    p[i] = 249 - 230 * density + gain;
    p[i + 1] = 243 - 90 * density + gain;
    p[i + 2] = 213 - 69 * density + gain;
    p[i + 3] = 255;
  });
  map.wrapS = map.wrapT = THREE.RepeatWrapping;
  map.repeat.set(5.5, 9);
  const fabric = new THREE.Mesh(new THREE.PlaneGeometry(1.32, 2.16).rotateX(-PI / 2),
    new THREE.MeshStandardMaterial({ map, roughness: 1 }));
  fabric.position.set(-.84, .009, 1.015);
  fabric.rotation.y = -.065;
  fabric.receiveShadow = true;
  return fabric;
}

function surface(rows, cols, point) {
  const positions = [], colors = [], indices = [];
  for (let i = 0; i <= rows; i++) {
    for (let j = 0; j <= cols; j++) {
      const [x, y, z, color] = point(i / rows, j / cols);
      positions.push(x, y, z);
      colors.push(color.r, color.g, color.b);
      if (!i || !j) continue;
      const a = i * (cols + 1) + j;
      indices.push(a - cols - 2, a - 1, a, a - cols - 2, a, a - cols - 1);
    }
  }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3));
  geo.setAttribute('color', new THREE.Float32BufferAttribute(colors, 3));
  geo.setIndex(indices);
  geo.computeVertexNormals();
  return geo;
}

export function makeCounter() {
  const root = new THREE.Group();
  root.name = 'Coffee break';
  const ceramic = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: .26 });
  const matte = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: .71, side: THREE.DoubleSide });
  const gold = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: .26, metalness: .30 });
  const gloss = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: .37, side: THREE.DoubleSide });
  const shade = new THREE.MeshBasicMaterial({
    transparent: true, depthWrite: false, color: 0x773c29,
    map: texture(96, 96, (p, i, u, v) => {
      p[i] = p[i + 1] = p[i + 2] = 255;
      p[i + 3] = 127 * exp(-19 * ((u - .5) ** 2 + (v - .5) ** 2));
    })
  });
  let item;
  const batches = new Map();
  function begin(name, x, y, z, rotation = 0, parent = root) {
    item = new THREE.Group();
    item.name = name;
    item.position.set(x, y, z);
    item.rotation.y = rotation;
    parent.add(item);
  }
  function add(g, color, material = matte) {
    if (!g.attributes.color) {
      const count = g.attributes.position.count;
      const values = new Float32Array(count * 3);
      const tint = new THREE.Color(color);
      for (let i = 0; i < count; i++) tint.toArray(values, 3 * i);
      g.setAttribute('color', new THREE.BufferAttribute(values, 3));
    }
    g.deleteAttribute('uv');
    if (!g.index) g.setIndex(Array.from({ length: g.attributes.position.count }, (_, i) => i));
    if (!batches.has(material)) batches.set(material, []);
    batches.get(material).push(g);
  }
  function finish() {
    for (const [material, parts] of batches) {
      const mesh = new THREE.Mesh(mergeGeometries(parts), material);
      mesh.castShadow = mesh.receiveShadow = true;
      item.add(mesh);
      parts.forEach(g => g.dispose());
    }
    batches.clear();
    return item;
  }
  function shadow(x, y, z, width, length, angle = 0) {
    const blob = new THREE.Mesh(new THREE.PlaneGeometry(width, length).rotateX(-PI / 2), shade);
    blob.position.set(x, y, z);
    blob.rotation.y = angle;
    blob.raycast = () => {};
    item.add(blob);
  }
  function block(x, y, z, w, h, d, tint, bevel = 0, material = matte) {
    const shape = bevel ? new RoundedBoxGeometry(w, h, d, 1, bevel) : new THREE.BoxGeometry(w, h, d);
    add(shape.translate(x, y, z), tint, material);
  }
  function oval(x, y, z, w, h, d, tint, angle = 0, material = matte) {
    const small = Math.max(w,h,d) < .022;
    add(new THREE.SphereGeometry(1, small ? 8 : 16, small ? 5 : 10).scale(w, h, d)
      .rotateZ(angle).translate(x, y, z), tint, material);
  }
  function ring(x, y, z, radius, thickness, tint, material = ceramic) {
    add(new THREE.TorusGeometry(radius, thickness, 7, 64).rotateX(PI / 2).translate(x, y, z), tint, material);
  }
  function vessel(profile, tint, material = ceramic, sides = 64) {
    add(new THREE.LatheGeometry(profile.map(p => new THREE.Vector2(...p)), sides), tint, material);
  }
  function curve(points, radius, tint, material = matte, segments = 18) {
    const path = new THREE.CatmullRomCurve3(points.map(p => vec(...p)));
    add(new THREE.TubeGeometry(path, segments, radius, 8), tint, material);
  }
  function saucer(radius, trim) {
    vessel([[0,.004],[.185,.004],[.197,.009],[.208,.019],[radius * .80,.031],
      [radius * .961,.053],[radius,.068],[radius,.079],[radius * .98,.085],[radius * .91,.074],
      [radius * .764,.054],[.233,.042],[.199,.038],[0,.038]],0xffefd4);
    ring(0,.079,0,radius * .993,.0045,trim,gold);
    ring(0,.061,0,radius * .818,.004,trim);
    shadow(0,.001,0,radius * 3.15,radius * 3.15);
  }

  root.add(wood());
  const cloth = gingham();
  root.add(cloth);
  begin('Selvedge',0,0,0,0,cloth);
  for (const side of [-1, 1]) {
    block(side * .65, -.0005, 0, .018, .005, 2.16, 0xd8e7c7);
    for (let i = 0; i < 60; i++) {
      block(side * .629, .0015, -1.057 + i * .036, .003, .0015, .015, 0xfff3d6);
    }
  }
  for (let i = 0; i < 98; i++) {
    block(-.651 + i * .01334, -.003, 1.095,.008,.006,.031 + .016 * sin(i * 2),0xeeeacb);
  }
  finish();
  begin('Paw shadows',.74,0,-.16);
  for (const s of [-1,1]) shadow(.286 * s,.001,.276,.44,.43);
  shadow(0,.001,.185,1.16,.36);
  finish();

  // Hand-thrown seafoam cup. The daisy follows the convex face and the milk
  // shapes are flat on the surface of the coffee, visible on a downward orbit.
  begin('cup',-.64,.011,.58,.13);
  saucer(.445,0xf4af4f);
  shadow(0,.039,0,.68,.68);
  vessel([[0,.038],[.153,.038],[.166,.044],[.167,.064],[.193,.074],
    [.222,.098],[.247,.14],[.261,.195],[.268,.302],[.269,.378],[.266,.40],[.255,.408],
    [.244,.402],[.241,.39],[.242,.193],[.20,.113],[0,.10]],0x5cc7b0);
  ring(0,.405,0,.255,.008,0xf6bd60,gold);
  ring(0,.067,0,.169,.005,0xffdb7e,gold);
  curve([[-.25,.328,0],[-.345,.347,0],[-.406,.291,0],[-.406,.221,0],
    [-.354,.164,0],[-.237,.147,0]],.037,0x62c8b0,ceramic,32);
  for (let i = 0; i < 8; i++) {
    const a = i * tau / 8, x = -.056 * sin(a), y = .247 + .056 * cos(a);
    oval(x,y,.264 - x * x * 2 + .044 * (y - .25),.022,.046,.009,0xfff4db,a,ceramic);
  }
  oval(0,.247,.271,.036,.036,.012,0xffaf3c,0,ceramic);
  for (const s of [-1,1]) {
    for (const [a,y,size] of [[.56,.282,.008],[.67,.226,.011],[.49,.196,.006],[.86,.313,.007]]) {
      oval(s * .266 * sin(a),y,.266 * cos(a),size,size,size,0xffe9ae,0,ceramic);
    }
  }
  vessel([[0,.369],[.238,.369],[.246,.378],[.245,.384],[.232,.387],[0,.387]],0xa64e20,gloss);
  ring(0,.386,0,.229,.009,0xe49c52);
  ring(0,.387,0,.219,.004,0xf6bc73);
  for (let i = 0; i < 4; i++) {
    const r = .165 - .033 * i, brow = .048 - i * .038;
    const heart = new THREE.Shape();
    heart.moveTo(0,brow - r);
    heart.bezierCurveTo(-r*.23,brow - r*.72,-r,brow - r*.46,-r,brow + r*.19);
    heart.bezierCurveTo(-r,brow + r*.73,-r*.31,brow + r*.85,0,brow + r*.40);
    heart.bezierCurveTo(r*.31,brow + r*.85,r,brow + r*.73,r,brow + r*.19);
    heart.bezierCurveTo(r,brow - r*.46,r*.23,brow - r*.72,0,brow - r);
    const g = new THREE.ShapeGeometry(heart, 12).rotateX(-PI / 2).translate(0,.388 + i * .00045,0);
    add(g, i % 2 ? 0xd08346 : 0xffe8b1);
  }
  finish();

  // Spiral pastry. Each wrap slowly skews around the curved centreline.
  begin('plate',.80,.002,.75,-.16);
  saucer(.461,0x359b8e);
  shadow(0,.044,-.026,1.05,.62);
  const honey = new THREE.Color(0xffbd48), crust = new THREE.Color(0xc45311);
  const butter = new THREE.Color(0xffdf86);
  function pastry(u,v) {
    const a = (u - .5) * 2.97;
    const b = -v * tau;
    const wrap = 7 * tau * u + 1.45 * sin(b) * sin(a * 1.52);
    const groove = pow(.5 + .5 * cos(wrap), 2);
    const size = .021 + .113 * pow(sin(PI * u),.76);
    const r = size * (1 - .19 * groove);
    const radial = .260 + cos(b) * r;
    const x = sin(a) * radial;
    const z = .162 - cos(a) * radial;
    const y = .052 + size * .86 + r * sin(b) * .88;
    const crustEdge = pow(.5 + .5 * cos(wrap - 1.06),12);
    const tint = crust.clone().lerp(honey,.79 - .64 * groove + .16 * sin(wrap))
      .lerp(butter,.57 * crustEdge);
    return [x,y,z,tint];
  }
  add(surface(144,28,pastry),null,gloss);
  for (let i = 0; i < 30; i++) {
    const [x,y,z] = pastry(.235 + (i*.129) % .531,.545 + .281 * ((i*.618)%1));
    oval(x,y,z,.0055,.004,.0041,0xffde96,i*2.11);
  }
  for (const s of [-1, 1]) oval(s*.26,.073,.141,.019,.018,.018,0xd76c18);
  for (let i = 0; i < 18; i++) {
    const a = tau * i / 18;
    oval(.406 * cos(a), .074, .406 * sin(a), .01, .004, .01, 0xe2a548);
  }
  // A little strawberry, two blueberries and a mint sprig.
  const strawberry = surface(18,24,(u,v)=>{
    const b = v * tau;
    const r = .076 * pow(sin(PI * u),.59) * (.63 + .64 * u);
    return [-.116 + r*cos(b) + .081*u, .072 + .129*u, .17 + r*sin(b),
      new THREE.Color(0xff8c48).lerp(new THREE.Color(0xde2821),Math.sqrt(u))];
  });
  add(strawberry,null,gloss);
  for (let i = 0; i < 5; i++) {
    const a = i * tau / 5;
    const g = new THREE.SphereGeometry(1,10,6).scale(.043,.009,.02).translate(.028,0,0)
      .rotateY(a).rotateZ(-.3).translate(-.036,.198,.17);
    add(g,0x6d9d3b);
  }
  for (let i = 0; i < 28; i++) {
    const a = i * 2.4, u = .23 + .69 * i / 28;
    const r = .076 * pow(sin(PI * u),.59) * (.63 + .64 * u);
    oval(-.116 + r*cos(a) + .081*u,.072 + .129*u,.17 + r*sin(a),.0035,.006,.0035,0xffd267,-.24);
  }
  for (const [x,z] of [[.076,.136],[.138,.217],[-.185,.174]]) {
    oval(x,.106,z,.048,.05,.048,0x3c4871,0,gloss);
    ring(x,.153,z,.014,.004,0x263355);
  }
  shadow(-.05,.044,.155,.58,.27);
  finish();

  begin('spoon',.05,.001,.84,.20);
  shadow(0,.001,0,.213,.98);
  shadow(0,.001,-.186,.31,.383);
  const bowl = surface(16,36,(r,v)=>{
    const a = -v * tau;
    const highlight = .32 + .45 * cos(a - .9) * r + .31 * pow(r,8) + .06 * sin(4*a);
    const c = new THREE.Color(0xb76016).lerp(new THREE.Color(0xffeb99),Math.max(.05,highlight));
    return [.084 * cos(a)*r*(1-.12*sin(a)), .005 + .049 * r*r,-.176 + .117*sin(a)*r,c];
  });
  add(bowl,null,gloss);
  const lip = new THREE.TorusGeometry(1,.046,6,40).scale(.084,.116,.10)
    .rotateX(-PI/2).translate(0,.054,-.176);
  add(lip,0xffce65,gold);
  const handle = surface(24,12,(u,v)=>{
    const a = -v * tau;
    const r = .017 + .014 * u + .012 * Math.exp(-((u - .9) ** 2) * 65);
    return [r * cos(a),.023 + .036 * pow(1-u,2.1) + .01*sin(a),-.067 + u*.32,
      new THREE.Color(0xe49c39).lerp(new THREE.Color(0xffdf89),.55 + .41*cos(a))];
  });
  add(handle,null,gloss);
  oval(0,.023,.253,.039,.012,.039,0xf8ba4e,0,gold);
  finish();

  begin('plant',-1.80,.002,.20);
  shadow(0,.001,0,.94,.81);
  vessel([[.001,0],[.168,0],[.195,.022],[.229,.138],[.244,.281],[.225,.345],
    [.224,.377],[.207,.377],[.191,.321],[0,.301]],0xca5a32,matte);
  ring(0,.366,0,.221,.024,0xe87942,matte);
  ring(0,.069,0,.213,.009,0xffce85,matte);
  vessel([[.232,.157],[.24,.186],[.243,.217],[.244,.245]],0xffdb9e);
  oval(0,.337,0,.201,.03,.205,0x70392b);
  for (let i = 0; i < 24; i++) {
    const a = tau * i / 24;
    oval(.241 * cos(a),.197,.241 * sin(a),.015,.016,.015,0xe17b41);
  }
  const greens = [0x497f33,0x29835e,0x73a536,0x51984b,0x86b748];
  for (let i = 0; i < 15; i++) {
    const a = i * 2.4;
    const height = .68 - .0252 * i;
    const length = .105 + i * .024;
    const tint = new THREE.Color(greens[i % greens.length]);
    const leaf = surface(16,8,(u,v)=>{
      const w = v * 2 - 1;
      const breadth = .11 * pow(sin(u * PI), .81) * (.63 + .65 * u);
      const y = .331 + height * u - length * .68 * pow(u,4) + w*w*breadth*.32;
      const r = length * u + .048;
      const c = tint.clone().lerp(new THREE.Color(0xb7d85c),u * .22 + (v === .5 ? .32 : .00));
      return [cos(a)*r + sin(a)*w*breadth, y, sin(a)*r - cos(a)*w*breadth,c];
    });
    add(leaf);
  }
  finish();

  begin('book',1.85,.002,.38);
  shadow(0,.001,0,1.46,1.09);
  const stack = finish();
  for (const [i, color, angle, width] of [
    [0,0x245e66,.075,.815],[1,0xc95037,-.095,.783],[2,0xe4a035,.146,.759]
  ]) {
    begin('Volume ' + (i + 1),.014 * i,i * .12,0,angle,stack);
    for (const y of [.011,.108]) block(0,y,0,width,.022,.549,color,.009);
    block(0,.059,-.019,width - .034,.086,.485,0xffdfae,.012);
    block(0,.059,.244,width,.119,.07,color,.032);
    for (const x of [-1,1]) {
      for (const inset of [.073,.098]) {
        block(x * (width / 2 - inset),.059,.278,.009,.076,.005,0xffdd81,.002,gold);
      }
    }
    for (let k = 0; k < 5; k++) {
      block(.043 * (k - 2),.059,.280,.013,.013,.004,0xffdd81,.001,gold);
    }
    if (i === 2) {
      for (const side of [-1,1]) {
        block(side * .338,.12,0,.004,.002,.459,0xffdf89);
        block(0,.12,side * .229,.681,.002,.004,0xffdf89);
      }
      ring(0,.121,0,.116,.004,0xffdf89,gold);
      ring(0,.121,0,.103,.0022,0xffdf89,gold);
      for (let k = 0; k < 8; k++) {
        const petal = new THREE.SphereGeometry(1,10,6).scale(.038,.003,.009)
          .translate(.040,.121,0).rotateY(k * PI / 4);
        add(petal,0xffdf89,gold);
      }
    }
    finish();
  }
  return root;
}
