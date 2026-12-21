import * as T from 'three'

// A few transparent patches in scene space. All motion is sampled from the
// film clock so stills, playback and a backwards seek use identical positions.
export function makeAtmosphere(scene) {
  const air = new T.Group()
  air.name = 'Window light'
  scene.add(air)
  const clock = { value: 0 }
  const yaw = { value: 0 }
  const strength = { value: 1 }
  const heat = { value: 1 }
  const day = { value: 1 }
  const uniforms = { clock, yaw, strength, heat, day }
  const shared = 'uniform float clock, yaw, strength, heat, day;\n'
  const layers = (geometry, vertex, fragment, order, additive = true) => {
    const material = new T.ShaderMaterial({
      uniforms, vertexShader: shared + vertex, fragmentShader: shared + fragment,
      transparent:true, depthWrite:false, side:T.DoubleSide, forceSinglePass:true,
      blending:additive ? T.AdditiveBlending : T.NormalBlending
    })
    const mesh = new T.Mesh(geometry, material)
    mesh.renderOrder = order
    mesh.frustumCulled = false
    mesh.raycast = () => {}
    air.add(mesh)
  }

  // A narrow, drifting ribbon of vapor above each warm spot on the latte.
  // The flow climbs through the ribbon and widens as it cools in the air.
  function copies(rows, records) {
    const g = new T.InstancedBufferGeometry().copy(new T.PlaneGeometry(2, 2, 1, rows))
    g.instanceCount = records.length
    g.setAttribute('params', new T.InstancedBufferAttribute(new Float32Array(records.flat()), 4))
    return g
  }
  layers(copies(42, [
    [-.112, .014, .462, .2],
    [ .015,-.062, .563, 2.6],
    [ .110, .035, .384, 4.1]
  ]), `
    attribute vec4 params;
    varying vec3 flow;
    void main() {
      float y = uv.y;
      float phase = y * 10.0 - clock * 2.62 + params.w;
      float eddy = sin(phase * .53 + params.w) + .43 * sin(phase * 1.43);
      float width = (.028 + .090 * y) * (1.0 + .20 * sin(phase));
      vec3 center = vec3(-.64 + params.x, .398 + y * params.z, .58 + params.y);
      center.x += .054 * y * y + (.007 + .039 * y) * eddy;
      center.z += y * .047 * sin(phase * .69 + .18);
      vec3 side = vec3(viewMatrix[0][0], 0.0, viewMatrix[2][0]);
      flow = vec3(position.x, y, phase);
      gl_Position = projectionMatrix * modelViewMatrix * vec4(center + side * position.x * width, 1.0);
    }
  `,`
    varying vec3 flow;
    void main() {
      float x = flow.x, y = flow.y, p = flow.z;
      float line = x + .21 * sin(1.76 * p + 3.5*x) + .055 * sin(3.14 * p - 5.2*x);
      float core = exp(-16.0 * line * line);
      float mist = exp(-4.3 * x*x);
      float fold = .54 + .46 * sin(p * 1.37 + x * 2.8);
      float fade = smoothstep(.0, .11, y) * (1.0 - smoothstep(.20, 1.0, y));
      float opacity = fade * (.24 * core * fold + .105 * mist) * heat;
      gl_FragColor = vec4(1.0, .988, .94, opacity);
    }
  `, 3, false)

  // Two feathered shafts between the actual arch and worktop. Camera-facing
  // cross sections keep the apparent softness consistent from either side.
  const rays = [
    [-2.57, .918, -1.88,  -.96, .01, .25, .47],
    [-1.94, 1.23, -1.88,   .06, .01, .87, .37]
  ]
  const shafts = copies(1, rays.map(r => [r[0], r[1], r[2], r[6]]))
  shafts.setAttribute('landing', new T.InstancedBufferAttribute(
    new Float32Array(rays.flatMap(r => r.slice(3, 6))), 3))
  layers(shafts,`
    attribute vec4 params;
    attribute vec3 landing;
    varying vec2 coord;
    void main() {
      vec3 center = mix(params.xyz, landing, uv.y);
      vec3 across = normalize(cross(cameraPosition - center, landing - params.xyz));
      vec3 point = center + across * position.x * params.w * (.53 + .68 * uv.y);
      coord = vec2(position.x, uv.y);
      gl_Position = projectionMatrix * modelViewMatrix * vec4(point, 1.0);
    }
  `,`
    varying vec2 coord;
    void main() {
      float x = coord.x, y = coord.y;
      float shaft = .068 * exp(-5.8*x*x) + .036 * exp(-55.0 * (x-.23)*(x-.23));
      float fade = smoothstep(.0,.14,y) * (1.0-smoothstep(.61,1.0,y));
      gl_FragColor = vec4(1.0, .865, .565, day * strength * shaft * fade);
    }
  `,1)

  // Sparse airborne dust. Each mote has a fixed home inside a shaft, a
  // different focal softness and a small local drift, with no respawn pops.
  const specks = []
  let seed = 194
  function random() {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0
    return seed / 4294967296
  }
  for (const ray of rays) {
    for (let i = 0; i < 24; i++) {
      const q = .08 + .84 * random()
      specks.push([
        T.MathUtils.lerp(ray[0],ray[3],q) + (random()-.5)*.57,
        T.MathUtils.lerp(ray[1],ray[4],q) + (random()-.5)*.19,
        T.MathUtils.lerp(ray[2],ray[5],q) + (random()-.5)*.83,
        random()
      ])
    }
  }
  // Negative fourth components are the times of passing reflections on the
  // cup, spoon, hanging light and saucer. Only one reflection peaks at a time.
  specks.push([-.64,.42,.58,-1.18], [.015,.062,.668,-3.36],
    [.39,1.186,-1.285,-6.09], [-.64,.097,.58,-7.52])
  layers(copies(1, specks),`
    attribute vec4 params;
    varying vec2 local;
    varying vec2 glow;
    void main() {
      vec3 center = params.xyz;
      float seed = params.w;
      float scale, light;
      local = position.xy;
      if (seed >= .0) {
        float a = seed * 174.0 + clock * (.43 + .35 * seed);
        center += vec3(.058 * sin(a), .09 * cos(.71*a), .076 * cos(a));
        float s = .5 + .5 * sin(a*2.77 + seed);
        scale = .010 + .024 * seed;
        light = (.099 + .79 * s*s*s) * (1.0 - .58*seed);
      } else {
        float dt = mod(clock + seed + 4.25, 8.50) - 4.25;
        float radius = seed > -2.0 ? .255 : seed > -4.0 ? .084 : seed > -7.0 ? .304 : .442;
        float a = yaw * .61 - .64 + .16 * dt;
        center.xz += vec2(sin(a), cos(a)) * radius;
        scale = radius < .1 ? .088 : .115;
        light = exp(-dt*dt*49.0);
      }
      glow = vec2(seed,light);
      vec4 eye = modelViewMatrix * vec4(center, 1.0);
      eye.xy += local * scale;
      gl_Position = projectionMatrix * eye;
    }
  `,`
    varying vec2 local;
    varying vec2 glow;
    void main() {
      float r = dot(local,local);
      float g;
      if (glow.x >= .0) {
        g = .22 * exp(-5.0*r) + .8 * exp(-42.0*r);
      } else {
        vec2 p = abs(mat2(.985,.174,-.174,.985)*local);
        float streak = exp(-57.0*p.y-5.5*p.x*p.x) + exp(-62.0*p.x-11.0*p.y*p.y);
        g = .43*streak + exp(-159.0*r) + .24*exp(-7.0*r);
      }
      float ambient = glow.x >= .0 ? mix(.33,1.0,day) : day;
      gl_FragColor = vec4(1.0, .91, .62, ambient * strength * glow.y * g);
    }
  `,4)

  return function update(t, camera, mode, selected, dusk = 0) {
    air.visible = mode === 'explore' || mode === 'tutor' || mode === 'quiz'
    if (!air.visible) return
    clock.value = t
    yaw.value = Math.atan2(camera.position.x + .64, camera.position.z - .58)
    strength.value = mode === 'explore' ? 1 : .69
    day.value = 1 - dusk
    heat.value = (mode === 'explore' && selected === 'cup' ? 1.26 : 1) * (1 - .38 * dusk)
  }
}
