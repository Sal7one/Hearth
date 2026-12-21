import * as THREE from 'three'

const { PI, cos, sin, exp, sqrt } = Math
const V = (x, y, z) => new THREE.Vector3(x, y, z)
const tint = (a, b, t) => new THREE.Color(a).lerp(new THREE.Color(b), t)
const soft = (n) => exp(-n * n)

// A closed loop of vertices per cross-section. Shared seam vertices keep the
// normals continuous as the viewer moves around the ears and cheek points.
function sculpt(count, rows, point) {
  const coords = [], colors = [], indices = []
  for (let row = 0; row < rows; row++) {
    for (let i = 0; i < count; i++) {
      const [x, y, z, color] = point(i / count, row)
      coords.push(x, y, z)
      colors.push(color.r, color.g, color.b)
      if (row === 0) continue
      const a = (row - 1) * count + i, b = (row - 1) * count + (i + 1) % count
      indices.push(a, b, a + count, b, b + count, a + count)
    }
  }
  const geo = new THREE.BufferGeometry()
  geo.setAttribute('position', new THREE.Float32BufferAttribute(coords, 3))
  geo.setAttribute('color', new THREE.Float32BufferAttribute(colors, 3))
  geo.setIndex(indices)
  geo.computeVertexNormals()
  return geo
}

// Surface coordinates shared by the head sculpt, cheek paint and expressions.
function face(a, y) {
  const s = sin(a), c = cos(a)
  const h = y / .34, r = sqrt(Math.max(0, 1 - h * h))
  const x = r * s * (.432 - .014 * h + .061 * s * s * soft((h + .15) / .34))
  const snout = .050 * soft(x / .152) * soft((y + .089) / .130)
  const cheek = .018 * soft((Math.abs(x) - .235) / .108) * soft((y + .083) / .09)
  const z = r * c * (.335 + .026 * s * s) + Math.max(0, c) * (snout + cheek)
  return V(x, y, z)
}

function headMesh() {
  // Two closely spaced rings follow the edge of the ivory mask. Its V shape
  // wraps around the muzzle, so it also reads in a three-quarter view.
  return sculpt(88, 46, (u, row) => {
    const a = u * PI * 2
    const edge = Math.asin((-.033 - .068 * soft(sin(a) / .38) - .105 * Math.max(0, -cos(a))) / .34)
    const mask = row < 18
    const lat = mask ? THREE.MathUtils.lerp(-PI / 2, edge, row / 17)
      : THREE.MathUtils.lerp(edge + .002, PI / 2, (row - 18) / 27)
    const { x, y, z } = face(a, .34 * sin(lat))
    const color = mask ? tint(0xffc383, 0xffefcd, cos(lat)) : tint(0xef672a, 0xff993c, (sin(lat) + 1) / 2)
    return [x, y, z, color]
  })
}

function earMesh() {
  const outline = new THREE.CatmullRomCurve3([
    V(-.168, -.026, 0), V(-.118, .128, 0), V(.012, .273, 0),
    V(.123, .363, 0), V(.169, .373, 0), V(.196, .327, 0),
    V(.192, .14, 0), V(.149, -.028, 0), V(.018, -.077, 0),
  ].reverse(), true)
  // Outward from the back, around a rolled peach lip, into a coral bowl.
  const rings = [
    [0, -.072, 0xe95728], [.78, -.046, 0xf2732d], [.93, -.022, 0xf7873d],
    [1, .022, 0xff9548], [.98, .052, 0xffac63], [.891, .079, 0xffb367],
    [.785, .087, 0xffbd70], [.68, .069, 0xffa351], [.663, .061, 0xe07653],
    [.645, .054, 0xc04c4d], [.585, .034, 0xc9484a], [.46, .017, 0xe06959],
    [.245, .003, 0xf68f78], [0, 0, 0xffa889],
  ]
  return sculpt(72, rings.length, (u, row) => {
    const [width, z, color] = rings[row]
    const p = outline.getPointAt(u).sub(V(.048, .145, 0)).multiplyScalar(width)
    return [.048 + p.x, .145 + p.y, z - p.y * .16, new THREE.Color(color)]
  })
}

function forelock() {
  return sculpt(20, 17, (u, row) => {
    const t = sin(PI * row / 32), a = u * PI * 2
    const r = sqrt(1 - t * t) * (1 - t * .39)
    return [-.128 * t * t + .106 * r * sin(a), .133 * t, .025 * t + .077 * r * cos(a),
      tint(0xfd8035, 0xffb251, t)]
  })
}

function pawMesh() {
  // Two indentations in the front of a single mitten form the toes.
  return sculpt(56, 21, (u, row) => {
    const a = u * PI * 2, lat = PI * (row / 20 - .5)
    const x = cos(lat) * sin(a), y = sin(lat), z = cos(lat) * cos(a)
    const fold = soft((Math.abs(x) - .298) / .095) * soft((y + .33) / .68) * Math.max(0, z)
    return [.117 * x, .087 * y, .120 * z - .022 * fold, tint(0xffebc2, 0xd89d6a, fold * .73)]
  })
}

/** Local Y=0 is the counter. All movement is sampled from the supplied clock. */
export function makePip() {
  const group = (parent, x = 0, y = 0, z = 0) => {
    const g = new THREE.Group()
    g.position.set(x, y, z)
    parent?.add(g)
    return g
  }
  const root = group()
  root.name = 'Pip'
  const material = (color, roughness = .56, options) =>
    new THREE.MeshStandardMaterial({ color, roughness, ...options })
  const vinyl = material(0xffffff, .62, { vertexColors: true })
  const orange = material(0xf87c30), cream = material(0xffebc2)
  const mint = material(0x75edcf), teal = material(0x1ead9f)
  const gold = material(0xffb635, .32, { metalness: .25 })
  const ink = material(0x192337, .48), eye = material(0x111c32, .26)
  const blush = material(0xff8a73), tongue = material(0xff827e)
  const glint = new THREE.MeshBasicMaterial({ color: 0xfffdfa })
  const sphere = new THREE.SphereGeometry(1, 28, 18)
  const bead = new THREE.SphereGeometry(1, 12, 8)
  const piece = (parent, geometry, mat, position, shadow = true) => {
    const mesh = new THREE.Mesh(geometry, mat)
    if (position) mesh.position.copy(position)
    mesh.castShadow = shadow
    mesh.receiveShadow = shadow
    parent.add(mesh)
    return mesh
  }
  const oval = (parent, mat, position, w, h, d, shadow = true) => {
    const mesh = piece(parent, Math.max(w, h) < .03 ? bead : sphere, mat, position, shadow)
    mesh.scale.set(w, h, d)
    return mesh
  }
  const stroke = (parent, points, radius) => {
    const path = new THREE.CatmullRomCurve3(points)
    piece(parent, new THREE.TubeGeometry(path, 14, radius, 8), ink, null, false)
    for (const p of [points[0], points.at(-1)]) oval(parent, ink, p, radius, radius, radius, false)
  }

  const chest = group(root)
  oval(chest, orange, V(0, -.053, -.015), .295, .331, .212)
  oval(chest, cream, V(0, -.049, .078), .198, .252, .151)
  const paw = pawMesh()
  oval(root, orange, V(.260, .059, .131), .107, .097, .177).rotation.y = .19
  piece(root, paw, vinyl, V(.286, .068, .271)).rotation.y = .12

  // A bent elbow lifts the waving paw out to the side of the cheek. The
  // wrist turns palm-out to reveal the soft pads hidden against the table.
  const shoulder = V(-.218, .085, .012), elbow = V(), axis = V(0, 0, 1), link = V()
  const upper = oval(root, orange, elbow, .105, .101, .15)
  const forearm = oval(root, orange, elbow, .098, .094, .14)
  const wrist = group(root)
  piece(wrist, paw, vinyl)
  const pads = group(wrist)
  oval(pads, blush, V(0, -.081, -.028), .049, .014, .039)
  for (const i of [-1, 0, 1]) {
    const bean = oval(pads, blush, V(i * .057, i ? -.060 : -.071, i ? .05 : .062), .019, .010, .025)
    bean.rotation.set(-.39, 0, i * .48)
  }
  function connect(mesh, start, end) {
    mesh.position.lerpVectors(start, end, .5)
    link.subVectors(end, start)
    mesh.scale.z = link.length() * .5 + .076
    mesh.quaternion.setFromUnitVectors(axis, link.normalize())
  }
  const scarf = group(root, 0, .173, 0)
  oval(scarf, teal, V(0, -.014, 0), .269, .076, .238).rotation.z = .08
  oval(scarf, mint, V(0, .028, 0), .292, .074, .259).rotation.z = -.08
  const tag = group(scarf, 0, -.047, .252)
  oval(tag, ink, V(0, 0, 0), .063, .063, .023)
  oval(tag, gold, V(0, 0, .013), .047, .047, .022)
  oval(tag, glint, V(-.016, .017, .033), .008, .008, .003, false)

  const head = group(root)
  piece(head, headMesh(), vinyl)
  const ears = [], looks = []
  const ear = earMesh()
  for (const s of [-1, 1]) {
    const pivot = group(head, s * .222, .166, -.076)
    piece(pivot, ear, vinyl).scale.x = s
    ears.push({ pivot, s })

    const p = face(s * .435, .042)
    const socket = group(head, p.x, p.y, p.z + .005)
    socket.rotation.y = s * .38
    const open = group(socket)
    oval(open, eye, V(0, 0, 0), .052, .076, .037, false)
    const shine = oval(open, glint, V(-.012, .026, .032), .015, .017, .008, false)
    oval(open, glint, V(.014, -.015, .036), .005, .005, .003, false)
    const closed = group(socket)
    stroke(closed, [V(-.044, -.009, .006), V(0, .023, .009), V(.044, -.009, .006)], .0115)
    looks.push({ open, closed, shine, s })
    const cheek = face(.622 * s, -.083)
    const rouge = oval(head, blush, cheek, .062, .023, .009, false)
    rouge.rotation.set(.31, s * .47, 0, 'YXZ')
  }
  const tuft = forelock()
  const first = piece(head, tuft, vinyl, V(-.009, .265, .072))
  const second = piece(head, tuft, vinyl, V(.096, .265, .074))
  second.scale.set(.8, .84, .8)
  second.rotation.z = -.31

  const nose = face(0, -.067)
  nose.z += .009
  oval(head, eye, nose, .062, .035, .038)
  oval(head, glint, V(-.017, nose.y + .015, nose.z + .033), .012, .004, .003, false)
  const smile = group(head)
  stroke(smile, [-1, -.55, 0, .55, 1].map(i => {
    const p = face(i * .181, -.152 + .029 * i * i)
    p.z += .005
    return p
  }), .0105)
  const mouth = group(head, 0, -.144, face(0, -.144).z + .004)
  mouth.rotation.x = .61
  // A shallow upward curve keeps the speaking expression friendly even
  // between syllables, when the opening is only a few pixels high.
  function lip(mat, width, height, y, z) {
    const geo = new THREE.SphereGeometry(1, 24, 14).scale(width, height, .013)
    const p = geo.attributes.position
    for (let i = 0; i < p.count; i++) {
      const end = (p.getX(i) / .064) ** 2
      p.setY(i, p.getY(i) + .024 * end)
      p.setZ(i, p.getZ(i) - .009 * end)
    }
    geo.computeVertexNormals()
    piece(mouth, geo, mat, V(0, y, z), false)
  }
  lip(ink, .064, .044, 0, .005)
  lip(tongue, .038, .017, -.022, .012)

  function animate(t, talking = false, happy = false, wave = false) {
    // The fourth argument can be a flag at startup, or the elapsed greeting
    // time for a replay that starts partway through a longer presentation.
    const age = typeof wave === 'number' ? wave : wave ? t : -1
    const lift = THREE.MathUtils.smoothstep(age, 0, .30) * (1 - THREE.MathUtils.smoothstep(age, 1, 1.3))
    const sway = lift * sin((age - .27) * PI * 4.8)
    const peek = talking || happy ? 0 : soft((t % 8.6 - 5.17) / .67) * (1 - lift)
    const breath = sin(t * 2.45)
    const chirp = talking ? .5 + .32 * sin(t * 19) + .18 * sin(t * 29.7) : 0
    const bounce = happy ? .043 * (.5 + .5 * sin(10.5 * t)) : 0
    wrist.position.set(-.286 - .238 * lift - .038 * sway,
      .068 + .259 * lift + .012 * sway + bounce * .32, .271 + .024 * lift)
    wrist.rotation.set(-1.79 * lift, -.12, .16 * lift + .49 * sway, 'ZXY')
    pads.visible = lift > .04
    elbow.set(-.265 - .158 * lift, .056 + .064 * lift, .129 + .056 * lift)
    connect(upper, shoulder, elbow)
    connect(forearm, elbow, wrist.position)
    chest.scale.y = 1 + .019 * breath + bounce * .44
    scarf.position.y = .173 + .004 * breath + bounce * .32
    scarf.rotation.z = -.06 * lift + .042 * peek
    tag.rotation.y = .084 * sin(t * 2.6) + .16 * sway
    tag.position.x = .014 * sway + (happy ? .019 * sin(t * 7) : 0)
    head.position.set(.027 * lift - .024 * peek,
      .565 + .008 * breath + .011 * chirp + bounce + .014 * lift - .014 * peek, .016 * peek)
    head.rotation.set(-.196 + .017 * sin(t * 1.33) + chirp * .052 + .191 * peek,
      .080 * sin(t * .92) - .29 * peek - .036 * lift,
      .045 * sin(t * 1.4 + .6) + (happy ? -.093 : 0) - .134 * lift + .019 * sway + .075 * peek, 'YXZ')
    first.rotation.z = .035 * sway - bounce * 2.85
    second.rotation.z = -.31 + .024 * sway - bounce * 2.2
    for (const { pivot, s } of ears) {
      const twitch = soft((t % 4.8 - 2.24 - s * .14) / .109)
      pivot.rotation.set(.042 * sin(2 * t + s) + .088 * peek, s * .1,
        s * (.015 * breath - .14 * twitch + (happy ? -.045 - bounce * 2 : 0)) + .028 * sway)
    }
    const blink = Math.max(soft((t % 5.2 - 1.61) / .068), soft((t % 5.2 - 4.56) / .086))
    for (const { open, closed, shine, s } of looks) {
      closed.visible = happy && !talking
      open.visible = !closed.visible
      open.position.set(-.012 * peek, -.008 * peek, 0)
      open.scale.y = 1 - .951 * blink + .04 * lift
      shine.position.x = -.012 + .003 * sin(1.5 * t + .25 * s)
      shine.scale.y = .017 + .005 * lift + .001 * breath
    }
    mouth.visible = talking
    smile.visible = !talking
    mouth.scale.y = .32 + .78 * chirp
    mouth.scale.x = .91 + .12 * sin(t * 11.7)
  }
  animate(0)
  return { root, animate }
}
