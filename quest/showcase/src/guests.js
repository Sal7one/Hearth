import * as THREE from 'three'
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js'

const { cos, sin, PI, sqrt, exp } = Math
const soft = n => exp(-n * n)
const clay = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: .65 })
const gloss = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: .29 })
const light = new THREE.MeshBasicMaterial({ vertexColors: true })
const ink = 0x182234, gold = 0xffb73d, ivory = 0xfff0ce

// Fuse all the static details in each moving part by finish. A complete face
// with glasses, curls and jewelry still needs only two head draw calls.
function part(parent, x = 0, y = 0, z = 0) {
  const node = new THREE.Group()
  node.position.set(x, y, z)
  parent.add(node)
  const batches = new Map()
  function add(g, tint, mat = clay) {
    const attr = g.getAttribute('position')
    const color = new THREE.Color(tint)
    if (!g.hasAttribute('color')) {
      const c = new Float32Array(attr.count * 3)
      for (let i = 0; i < attr.count; i++) color.toArray(c, i * 3)
      g.setAttribute('color', new THREE.BufferAttribute(c, 3))
    }
    g.deleteAttribute('uv')
    if (!batches.has(mat)) batches.set(mat, [])
    batches.get(mat).push(g)
  }
  function oval(color, x, y, z, w, h, d, tilt = 0, yaw = 0, mat) {
    const detail = w >= .19 ? 32 : w >= .035 ? 18 : 12
    add(new THREE.SphereGeometry(1, detail, detail * .5 + 2)
      .scale(w, h, d).rotateZ(tilt).rotateY(yaw).translate(x, y, z), color, mat)
  }
  function line(color, radius, points, mat) {
    const path = new THREE.CatmullRomCurve3(points.map(p => new THREE.Vector3(...p)))
    add(new THREE.TubeGeometry(path, 14, radius, 7), color, mat)
    for (const p of [points[0], points.at(-1)]) {
      add(new THREE.SphereGeometry(radius, 8, 5).translate(...p), color, mat)
    }
  }
  function ring(color, x, y, z, r, thickness, yaw = 0, mat = gloss) {
    add(new THREE.TorusGeometry(r, thickness, 8, 42).rotateY(yaw).translate(x, y, z), color, mat)
  }
  function finish() {
    for (const [mat, pieces] of batches) {
      const mesh = new THREE.Mesh(mergeGeometries(pieces), mat)
      mesh.castShadow = mesh.receiveShadow = mat === clay
      node.add(mesh)
      pieces.forEach(p => p.dispose())
    }
    batches.clear()
    return node
  }
  return { add, oval, line, ring, finish }
}

// A shell with a variable-height rim, used for cheeks, hairlines and knitwear.
function shell(rows, cols, point) {
  const xyz = [], colors = [], indices = []
  for (let j = 0; j <= rows; j++) {
    for (let i = 0; i < cols; i++) {
      const [x, y, z, color] = point(2 * PI * (i / cols - .5), j / rows)
      xyz.push(x, y, z)
      colors.push(color.r, color.g, color.b)
      if (!j) continue
      const a = (j - 1) * cols + i, b = (j - 1) * cols + (i + 1) % cols
      indices.push(a, b, a + cols, b, b + cols, a + cols)
    }
  }
  const geometry = new THREE.BufferGeometry()
  geometry.setAttribute('position', new THREE.Float32BufferAttribute(xyz, 3))
  geometry.setAttribute('color', new THREE.Float32BufferAttribute(colors, 3))
  geometry.setIndex(indices)
  geometry.computeVertexNormals()
  return geometry
}

function costume(body, i, skin) {
  const knit = [0x17857a, 0xd46838, 0x8273c7][i]
  const trim = [0x26b49d, 0xf39045, 0xa194ed][i]
  body.oval(knit, 0, .064, 0, .30, .322, .20)
  body.oval(skin, 0, .359, 0, .106, .18, .107)
  for (const s of [-1, 1]) {
    body.oval(knit, s * .254, .123, .007, .121, .194, .148, s * .48)
    body.oval(knit, s * .267, .086, .127, .116, .105, .159, 0, -s * .26)
    body.oval(trim, s * .223, .079, .24, .10, .089, .055, 0, -s * .42)
    body.oval(skin, s * .183, .055, .30, .094, .065, .092, 0, s * .33)
    body.oval(skin, s * .136, .084, .296, .044, .036, .045)
    if (i === 0) {
      body.oval(ivory, s * .088, .316, .106, .095, .049, .070, s * .27)
    } else if (i === 2) {
      body.oval(trim, s * .096, .317, .066, .137, .067, .123, s * .25)
      body.line(ivory, .008, [[.08 * s, .307, .163], [.067 * s, .232, .185], [.076 * s, .155, .203]])
      body.oval(gold, s * .076, .146, .203, .012, .018, .011)
    }
  }
  if (i === 0) {
    body.oval(gold, 0, .282, .164, .028, .028, .013, 0, 0, gloss)
    body.oval(0x7ff1d7, 0, .282, .176, .016, .016, .008)
  } else if (i === 1) {
    body.oval(0x224652, 0, .321, 0, .164, .06, .156)
    body.line(0xffc276, .011, [[-.24, .22, .067], [-.16, .194, .156], [0, .185, .19], [.16, .194, .156], [.24, .22, .067]])
    body.line(0xffc276, .011, [[-.24, .184, .096], [-.16, .153, .166], [0, .146, .197], [.16, .153, .166], [.24, .184, .096]])
  }
}

function hairStyle(head, i, hair) {
  const cap = new THREE.Color(hair)
  head.add(shell(17, 64, (a, t) => {
    const edge = -.49 + 1.16 * THREE.MathUtils.smoothstep(cos(a), .25, .73) + .09 * sin(a * 4)
    const r = THREE.MathUtils.lerp(edge, PI / 2, t)
    const radius = cos(r) * (1 - .15 * soft(t * 9))
    return [.349 * radius * sin(a), .369 * sin(r), .329 * radius * cos(a) - .024, cap]
  }))
  if (i === 0) {
    // Soft shoulder-length waves and a little five-petal hair clip.
    head.oval(hair, 0, -.039, -.133, .359, .405, .257)
    for (const s of [-1, 1]) {
      head.oval(hair, s * .287, -.145, -.088, .123, .281, .178, s * .106)
      head.oval(hair, s * .243, -.305, -.12, .125, .151, .146, s * .3)
      head.oval(hair, s * .284, .127, .074, .081, .185, .098, s * .24)
      head.ring(gold, s * .343, -.122, .074, .039, .010, s * .35)
      head.oval(gold, s * .343, -.084, .078, .017, .017, .017, 0, 0, gloss)
    }
    head.oval(hair, -.111, .260, .162, .231, .087, .123, .36)
    head.oval(hair, .183, .225, .142, .180, .095, .123, -.67)
    for (let k = 0; k < 5; k++) {
      const a = k * PI * .4
      head.oval(ivory, -.227 + .03 * cos(a), .214 + .033 * sin(a), .277 + .014 * cos(a), .03, .019, .014, a, -.41)
    }
    head.oval(gold, -.232, .214, .287, .022, .022, .015, 0, -.41)
  } else if (i === 1) {
    head.oval(hair, -.105, .271, .115, .236, .116, .156, .28)
    head.oval(hair, .158, .246, .132, .169, .093, .136, -.53)
    for (const s of [-1, 1]) {
      head.oval(hair, s * .29, .127, .046, .063, .168, .124, s * .176)
      head.oval(0x897876, s * .303, .073, .13, .024, .08, .027, s * .15)
    }
  } else {
    head.oval(hair, 0, -.074, -.152, .369, .292, .235)
    for (const s of [-1, 1]) {
      head.oval(hair, s * .289, -.087, -.071, .096, .245, .182, -s * .18)
      head.oval(hair, s * .202, .173, .134, .128, .065, .085, -.59 * s)
      head.oval(0xffcf53, s * .326, -.083, .110, .022, .022, .015)
    }
    head.oval(0xf49625, 0, .224, -.01, .318, .195, .307)
    const rib = new THREE.Color(0xffb731)
    head.add(shell(13, 156, (a, t) => {
      const r = (.366 + .003 * cos(39 * a) - .018 * t) * (1 - .15 * (2 * t - 1) ** 8)
      return [r * sin(a), .147 + .135 * t + .018 * sin(a), r * cos(a) - .01, rib]
    }))
    head.oval(0x146763, .193, .220, .296, .049, .049, .014, 0, .57)
    head.oval(0x89edd6, .2, .22, .306, .022, .022, .012, 0, .57)
  }
}

export function makeGuest(index) {
  const root = new THREE.Group()
  root.name = ['Mamá', 'Papá', 'Luna'][index]
  const skin = [0xe99f72, 0xc77e54, 0xf6b488][index]
  const hair = [0x492638, 0x32212a, 0x963a23][index]
  const faceColor = new THREE.Color(skin)
  const flush = new THREE.Color(index === 1 ? 0xc7604b : 0xf27568)
  const body = part(root)
  costume(body, index, skin)
  const torso = body.finish()
  const head = part(root, 0, .73)
  const width = [.306, .318, .299][index], depth = .28
  const profile = y => Math.max(0, 1 - (y / .33) ** 2) ** .41
  const front = (x, y) => depth * sqrt(Math.max(0, profile(y) ** 2 - (x / width) ** 2))
  head.add(shell(38, 66, (a, t) => {
    const y = .33 * sin(PI * (t - .5)), r = profile(y)
    const x = width * r * sin(a)
    const blush = soft((Math.abs(x) - .191) / .061) * soft((y + .081) / .045) * Math.max(0, cos(a))
    return [x, y, depth * r * cos(a), faceColor.clone().lerp(flush, blush * .88)]
  }))
  hairStyle(head, index, hair)
  if (index === 1) {
    // Follow the jaw profile around the chin, clear of the animated lips.
    const beard = new THREE.Color(0x482a2b)
    head.add(shell(16, 60, (a, t) => {
      const edge = -.225 + .25 * (1 - soft(a / .92))
      const y = -.333 + (.333 + edge) * t
      const r = profile(y * .98) * (1.04 - .066 * t ** 12)
      return [width * r * sin(a), y, depth * r * cos(a), beard]
    }))
    head.line(ink, .009, [[-.049, 0, .299], [0, .012, .311], [.049, 0, .299]])
  }
  const eyes = []
  const brows = part(root)
  for (const s of [-1, 1]) {
    head.oval(skin, s * width, -.028, -.006, .059, .074, .061)
    head.oval(index === 1 ? 0xb36549 : 0xda8165, s * (width + .018), -.031, .042, .028, .044, .019)
    const eyeX = s * .127
    const eye = part(root, eyeX, -.003, front(eyeX, 0))
    eye.oval(ink, 0, 0, .005, .039, .055, .024, 0, 0, gloss)
    eye.oval(0xfffef9, -.010, .017, .026, .012, .013, .006, 0, 0, light)
    eye.oval(0xc1f7ff, .011, -.016, .028, .004, .004, .002, 0, 0, light)
    const eyeNode = eye.finish()
    eyeNode.rotation.y = s * .35
    eyes.push(eyeNode)
    brows.line(hair, index === 1 ? .018 : .012, [[.079, .101], [.124, .117], [.176, .105]]
      .map(([x, y]) => [s * x, y, front(x, y) + .006]))
    if (index === 1) {
      head.ring(ink, s * .138, .002, .278, .091, .010, s * .26)
      head.line(ink, .009, [[s * .227, .01, .254], [s * .29, .025, .147], [s * .333, .017, .039]])
      head.oval(gold, s * .22, .01, .266, .009, .009, .008)
      head.oval(0x482a2b, s * .051, -.094, .268, .055, .019, .016, -s * .204, s * .21)
    } else if (index === 2) {
      for (const [x, y] of [[.144, -.079], [.182, -.091], [.211, -.066]]) {
        head.oval(0xae543c, s * x, y, front(x, y), .007, .007, .006)
      }
    }
  }
  head.oval([0xe18b64, 0xba6848, 0xf69c79][index], 0, -.051, .277, .039, .028, .033)
  const neck = head.finish()
  const browLine = brows.finish()
  neck.add(...eyes, browLine)
  const smile = part(neck)
  smile.line(0x572737, .010, [-1, -.5, 0, .5, 1].map(k => {
    const x = k * .068, y = -.155 + .029 * k * k
    return [x, y, front(x, y) + .005]
  }))
  const resting = smile.finish()
  const mouth = part(neck, 0, -.145, front(0, -.145) + .005)
  function curveLip(color, w, h, y, z) {
    const geo = new THREE.SphereGeometry(1, 24, 14).scale(w, h, .012)
    const p = geo.attributes.position
    for (let k = 0; k < p.count; k++) {
      const edge = (p.getX(k) / .066) ** 2
      p.setY(k, p.getY(k) + .018 * edge)
      p.setZ(k, p.getZ(k) - .009 * edge)
    }
    geo.computeVertexNormals()
    mouth.add(geo.translate(0, y, z), color)
  }
  curveLip(0x5a2231, .066, .046, 0, 0)
  curveLip(0xff9288, .038, .016, -.022, .008)
  curveLip(ivory, .049, .010, .021, .007)
  const speaking = mouth.finish()
  speaking.rotation.x = .36

  function animate(t, talking = false, activeIndex = -1) {
    const phase = index * 1.8
    const voice = talking ? .5 + .30 * sin((20 + index) * t + phase) + .2 * sin(14 * t) : 0
    const breath = sin((2.13 + index * .12) * t + phase)
    const listening = !talking && activeIndex >= 0 && activeIndex < 3 && index !== activeIndex
    const side = listening ? Math.sign(activeIndex - index) : 0
    const beat = (t + phase * .63) % 5.6
    // Mamá leans in, Papá gives a double nod and Luna raises her eyebrows.
    // Their attention follows the speaker without turning away from the viewer.
    const lean = listening && index === 0 ? .45 + .55 * soft((beat - 1.64) / .83) : 0
    const nod = listening && index === 1
      ? soft((beat - 1.16) / .18) + .57 * soft((beat - 1.63) / .16) : 0
    const perk = listening && index === 2 ? soft((beat - 3.15) / .56) : 0
    const stress = talking ? soft(((t + phase) % 1.93 - .72) / .28) : 0
    const yaw = side * (.15 + .038 * sin(1.54 * t + phase)) + .039 * sin(.84 * t + phase)
    torso.scale.y = 1 + breath * .012 + stress * .014
    torso.rotation.y = .19 * yaw
    neck.position.set(side * (.013 + .019 * lean),
      .73 + .006 * breath + .009 * voice + .013 * (perk - nod), .015 * lean + .012 * stress)
    neck.rotation.set(-.17 + .018 * breath + .031 * voice + .103 * nod - .048 * perk,
      yaw, .032 * sin(1.18 * t + phase) - side * (.022 + .076 * lean + .054 * perk), 'YXZ')
    const blink = soft(((t + phase) % (3.83 + .16 * index) - 2.51) / .082)
    const lift = .008 * stress + .012 * perk + .006 * lean + .004 * nod
    browLine.position.set(0, lift, -.37 * lift)
    for (const eye of eyes) {
      const x = Math.sign(eye.rotation.y) * .127 + .006 * side
      const y = -.003 + .002 * perk - .002 * nod
      eye.position.set(x, y, front(x, y))
      eye.scale.y = (1 - .93 * blink) * (1 + .06 * perk - .12 * nod - .04 * lean)
    }
    resting.visible = !talking
    speaking.visible = talking
    speaking.scale.set(.93 + .13 * sin(11 * t + phase), .26 + .88 * voice, 1)
  }
  animate(0)
  return { root, animate }
}
