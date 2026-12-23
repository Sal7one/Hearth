// Shared by the headset (Vulkan GLSL) and quest/dream/preview (WebGL 2). Keep it portable: plain
// functions only, no uniforms, no samplers in signatures except through DREAM_NOISE(uv).
//
// "Dream space" is x right, y ahead of the wearer, z up, in metres from where they sit.

const vec3 DREAM_MOON = vec3(-0.262, 0.862, 0.434);
const vec3 DREAM_FIRE = vec3(-1.55, 2.25, 0.42);
const vec3 DREAM_WARM = vec3(1.0, 0.36, 0.09);
const vec3 DREAM_MINT = vec3(0.30, 0.86, 0.72);

float dreamHash(float n) { return fract(sin(n * 12.9898) * 43758.5453); }
vec3 dreamHash3(vec3 p) {
  p = fract(p * vec3(0.1031, 0.1030, 0.0973));
  p += dot(p, p.yxz + 33.33);
  return fract((p.xxy + p.yxx) * p.zyx);
}

// The boundary between the real room and the dream, spreading out from the wearer.
float dreamFront(float reveal) { return pow(130.0, reveal) - 1.0; }

// Positive inside the dream. Ragged, so the edge arrives like frost instead of a circle.
float dreamInside(vec3 p, float reveal) {
  float r = length(p.xy);
  float ragged = sin(p.x * 3.1 + p.z * 2.0) * sin(p.y * 2.7 - p.z * 1.3);
  return dreamFront(reveal) - r * (1.0 + 0.10 * ragged) - 0.02;
}

// New ground swells up out of the floor as the front passes under it.
vec3 dreamArrive(vec3 p, float reveal) {
  float r = length(p.xy);
  float settled = clamp((dreamFront(reveal) - r) / (0.9 + r * 0.55), 0.0, 1.0);
  float left = 1.0 - settled;
  p.z -= left * left * (0.35 + r * 0.16);
  return p;
}

float dreamFlicker(float t) {
  return 0.86 + 0.09 * sin(t * 11.3) * sin(t * 7.1 + 1.3) + 0.07 * sin(t * 3.7) + 0.05 * sin(t * 23.0 + sin(t * 5.0));
}

vec3 dreamSway(vec3 p, float weight, float t) {
  float gust = 0.6 + 0.4 * sin(t * 0.31 + p.x * 0.35 + p.y * 0.22);
  float a = sin(t * 1.25 + p.x * 1.7 + p.y * 1.1) + 0.5 * sin(t * 2.9 + p.x * 4.1 - p.y * 3.3);
  p.x += a * weight * gust * 0.030;
  p.y += cos(t * 1.05 + p.y * 2.1 + p.x) * weight * gust * 0.022;
  p.z += sin(t * 1.7 + p.x * 2.7) * weight * gust * 0.010;
  return p;
}

// Smooth gradient used by the dome, the haze over distance and the far edge of the cloud sea.
vec3 dreamAir(vec3 d) {
  float up = d.z;
  float side = dot(normalize(d.xy + vec2(1e-4)), vec2(0.80, 0.60)) * 0.5 + 0.5;
  vec3 low = mix(vec3(0.150, 0.140, 0.400), vec3(1.00, 0.330, 0.200), side * side);
  vec3 mid = mix(vec3(0.070, 0.070, 0.270), vec3(0.420, 0.130, 0.300), side);
  vec3 high = vec3(0.018, 0.022, 0.110);
  vec3 c = mix(low, mid, smoothstep(-0.02, 0.20, up));
  c = mix(c, vec3(0.045, 0.042, 0.190), smoothstep(0.14, 0.42, up));
  c = mix(c, high, smoothstep(0.36, 0.95, up));
  float m = max(dot(d, DREAM_MOON), 0.0);
  return c + vec3(0.30, 0.34, 0.52) * (0.30 * pow(m, 24.0) + 0.55 * pow(m, 220.0));
}

vec3 dreamHazeOver(vec3 colour, vec3 p, vec3 eye) {
  vec3 ray = p - eye;
  float far = length(ray);
  float amount = 1.0 - exp(-max(far - 8.0, 0.0) * 0.0092);
  vec3 d = ray / max(far, 0.001);
  return mix(colour, dreamAir(normalize(vec3(d.xy, max(d.z, 0.015)))) * 0.92, amount);
}

vec3 dreamTone(vec3 c) {
  c *= 1.55;
  c = c * (1.0 + c * 0.06) / (1.0 + c * 0.62);
  float grey = dot(c, vec3(0.3, 0.55, 0.15));
  return max(mix(vec3(grey), c, 1.12), vec3(0.0));
}

// --- sky -------------------------------------------------------------------------------------------

// One star at most per cell of a cube map grid, kept clear of the cell walls so none are cut in half.
vec3 dreamStars(vec3 d, float t) {
  vec3 w = abs(d);
  float face = w.x > w.y && w.x > w.z ? 0.0 : (w.y > w.z ? 1.0 : 2.0);
  vec3 r = face < 0.5 ? d.yzx : (face < 1.5 ? d.zxy : d.xyz);
  vec2 st = r.xy / abs(r.z);
  face += r.z > 0.0 ? 3.0 : 0.0;
  vec3 total = vec3(0.0);
  for (int layer = 0; layer < 3; layer++) {
    float scale = layer == 0 ? 7.0 : (layer == 1 ? 17.0 : 34.0);
    vec2 q = st * scale;
    vec2 cell = floor(q);
    vec3 h = dreamHash3(vec3(cell + 57.0, face * 13.0 + float(layer) * 5.0 + 3.0));
    float gap = length(q - cell - 0.25 - 0.5 * h.xy) / scale;
    float size = (layer == 0 ? 0.0034 : (layer == 1 ? 0.0021 : 0.0015)) * (0.75 + 0.5 * h.z);
    float shine = exp(-gap * gap / (size * size));
    if (layer == 0) shine += 0.10 * exp(-gap * 170.0);
    float shown = step(0.42, fract(h.z * 17.0 + h.x));
    float twinkle = 0.70 + 0.30 * sin(t * (0.6 + h.x * 1.8) + h.y * 40.0);
    vec3 tint = mix(vec3(0.62, 0.76, 1.0), vec3(1.0, 0.82, 0.62), fract(h.y * 9.0));
    total += tint * shine * shown * twinkle * (layer == 0 ? 1.9 : (layer == 1 ? 1.0 : 0.62));
  }
  return total;
}

vec3 dreamSky(vec3 d, float t) {
  vec3 c = dreamAir(d);
  float high = smoothstep(0.02, 0.34, d.z);
  // A river of dust and stars across the zenith.
  vec3 axis = normalize(vec3(0.66, 0.42, -0.50));
  float across = dot(d, axis);
  vec3 dust = DREAM_NOISE(d.xy * 0.42 + d.z * 0.17).rgb;
  float river = exp(-across * across * 13.0) * high;
  c += river * (vec3(0.13, 0.10, 0.27) * dust.r * 1.9 + vec3(0.30, 0.12, 0.17) * dust.g * dust.g);
  float moonGap = distance(d, DREAM_MOON);
  float clear = smoothstep(0.112, 0.128, moonGap);
  c += dreamStars(d, t) * smoothstep(0.03, 0.40, d.z) * (0.55 + river * 1.5) * clear;
  // Aurora: two curtains, folded by slow noise, brightest along their lower hem.
  vec2 plane = d.xy / (d.z + 0.32);
  float fold = DREAM_NOISE(plane * 0.085 + vec2(t * 0.0016, -t * 0.0011)).r;
  float rays = DREAM_NOISE(vec2(plane.x * 0.55 + fold * 1.2, plane.y * 0.05 + t * 0.004)).b;
  for (int i = 0; i < 2; i++) {
    float line = plane.y - (i == 0 ? 0.75 : 1.65) - (fold - 0.5) * 2.6 - 0.22 * sin(plane.x * 1.3 + t * 0.05 + float(i) * 2.0);
    float hem = smoothstep(0.06, 0.0, line) * exp(line * 2.3);
    vec3 tint = mix(vec3(0.10, 0.95, 0.66), vec3(0.52, 0.22, 0.95), smoothstep(-0.05, -0.75, line));
    c += tint * hem * (0.25 + rays * 0.95) * smoothstep(0.10, 0.36, d.z) * (i == 0 ? 0.34 : 0.24);
  }
  // Moon.
  if (moonGap < 0.128) {
    vec3 east = normalize(cross(DREAM_MOON, vec3(0.0, 0.0, 1.0)));
    vec3 north = cross(east, DREAM_MOON);
    vec2 q = vec2(dot(d, east), dot(d, north)) / 0.120;
    float r2 = dot(q, q);
    float bulge = sqrt(max(1.0 - r2, 0.0));
    vec2 wrap = q * (1.0 + 0.35 * (1.0 - bulge));
    vec3 n = DREAM_NOISE(wrap * 0.17 + 0.31).rgb;
    float seas = smoothstep(0.44, 0.58, n.r);
    float craters = DREAM_NOISE(wrap * 0.55 + 0.7).g;
    vec3 face = mix(vec3(1.02, 0.95, 0.80), vec3(0.58, 0.57, 0.68), seas * 0.85);
    face *= 0.80 + 0.40 * craters;
    float day = smoothstep(-0.55, 0.65, dot(normalize(vec3(q, bulge + 0.05)), normalize(vec3(0.55, 0.30, 0.78))));
    c = mix(c, face * (0.12 + 1.05 * day) * (0.72 + 0.28 * bulge), smoothstep(1.0, 0.975, sqrt(r2)));
  }
  // Long thin clouds, lit from below by the afterglow.
  float wisp = DREAM_NOISE(vec2(atan(d.x, d.y) * 0.32 + t * 0.0006, d.z * 1.9)).g;
  float band = smoothstep(0.50, 0.85, wisp) * smoothstep(0.0, 0.07, d.z) * smoothstep(0.34, 0.12, d.z);
  c = mix(c, dreamAir(vec3(d.xy, 0.0)) * 1.12 + 0.02, band * 0.55);
  return c;
}

// Positive where the sky has already closed over the room. It climbs from the horizon to the zenith.
float dreamSkyInside(vec3 d, float reveal, float grain) {
  return clamp((reveal - 0.42) / 0.56, 0.0, 1.0) * 1.35 - 0.12 - max(d.z, 0.0) * 1.05 - grain * 0.16;
}

// --- cloud sea ----------------------------------------------------------------------------------------

float dreamSwell(vec2 p, float t) {
  return 0.55 * sin(p.x * 0.13 + t * 0.10) + 0.45 * sin(p.y * 0.17 - t * 0.08 + p.x * 0.05) + 0.25 * sin((p.x + p.y) * 0.31 + t * 0.15);
}

float dreamBillow(vec2 p, float t) {
  vec3 a = DREAM_NOISE(p * 0.0135 + vec2(t * 0.00055, t * 0.0003)).rgb;
  vec3 b = DREAM_NOISE(p * 0.041 - vec2(t * 0.0009, -t * 0.0004) + a.r * 0.10).rgb;
  return a.g * 0.62 + b.g * 0.30 + b.b * 0.08;
}

vec3 dreamClouds(vec3 p, vec3 eye, float t) {
  float h = dreamBillow(p.xy, t);
  float toward = dreamBillow(p.xy + normalize(DREAM_MOON.xy) * 1.5, t);
  float lit = clamp(0.48 + (h - toward) * 4.2, 0.0, 1.0);
  vec3 ray = normalize(p - eye);
  float warm = dot(normalize(ray.xy), vec2(0.80, 0.60)) * 0.5 + 0.5;
  vec3 shade = mix(vec3(0.052, 0.050, 0.190), vec3(0.200, 0.075, 0.200), warm);
  vec3 crest = mix(vec3(0.34, 0.36, 0.66), vec3(1.00, 0.46, 0.38), warm * warm);
  vec3 c = mix(shade, crest, lit * smoothstep(0.25, 0.72, h));
  float path = pow(max(dot(normalize(ray.xy), normalize(DREAM_MOON.xy)), 0.0), 60.0);
  c += vec3(0.55, 0.55, 0.62) * path * smoothstep(0.42, 0.75, h) * lit * 0.8;
  float r = length(p.xy);
  vec3 edge = dreamAir(normalize(vec3(ray.xy, 0.0)));
  return mix(c, edge, smoothstep(26.0, 86.0, r));
}

// --- solids -------------------------------------------------------------------------------------------

vec3 dreamSolid(vec4 baked, float fire, vec3 p, vec3 eye, float t, float reveal, float energy) {
  vec3 c = baked.rgb * baked.rgb * 4.0;
  float twinkle = 1.0 + baked.a * 0.22 * sin(t * 1.9 + p.x * 5.0 + p.y * 3.0 + p.z * 4.0);
  c *= twinkle * (1.0 + baked.a * energy * 0.8);
  c += DREAM_WARM * fire * 3.0 * dreamFlicker(t) * (1.0 + energy * 1.4);
  c = dreamHazeOver(c, p, eye);
  // The leading edge of the dream glows for a moment.
  float gap = dreamInside(p, reveal);
  float width = 0.10 + length(p.xy) * 0.07;
  c += mix(DREAM_MINT, vec3(1.0, 0.75, 0.45), 0.25) * 1.5 * smoothstep(width, 0.0, gap);
  return c;
}

// --- moving lights --------------------------------------------------------------------------------------

struct DreamMote { vec3 p; float size; float light; float spin; };

// kind: 0 firefly, 1 petal, 2 ember, 3 distant lantern
DreamMote dreamMote(vec3 home, float seed, float kind, float t, float energy) {
  DreamMote m;
  float a = dreamHash(seed + 0.13), b = dreamHash(seed + 7.7), c = dreamHash(seed + 19.1);
  m.spin = 0.0;
  if (kind < 0.5) {
    m.p = home + vec3(sin(t * (0.15 + a * 0.2) + b * 40.0), cos(t * (0.13 + b * 0.2) + c * 40.0), 0.5 * sin(t * (0.3 + c * 0.3) + a * 40.0)) * (0.35 + 0.5 * c);
    m.size = 0.016 + 0.014 * a;
    m.light = pow(0.5 + 0.5 * sin(t * (0.7 + b) + a * 60.0), 3.0);
  } else if (kind < 1.5) {
    float life = fract(t * (0.028 + 0.02 * a) + b);
    m.p = home + vec3(-1.5 * life + 0.45 * sin(life * 14.0 + c * 6.0), 0.8 * life + 0.35 * cos(life * 11.0 + a * 6.0), -life * home.z);
    m.size = 0.015 + 0.010 * c;
    m.light = smoothstep(0.0, 0.06, life) * smoothstep(1.0, 0.94, life);
    m.spin = t * (0.8 + a * 1.6) + b * 30.0;
  } else if (kind < 2.5) {
    float life = fract(t * (0.16 + 0.16 * a) + b);
    float wide = 0.06 + life * (0.22 + 0.3 * energy);
    m.p = DREAM_FIRE + vec3(sin(life * 9.0 + c * 40.0) * wide, cos(life * 7.0 + a * 40.0) * wide, life * (1.5 + b + energy * 1.6) - 0.15);
    m.size = (0.009 + 0.008 * c) * (1.0 + energy * 0.6);
    m.light = (1.0 - life) * smoothstep(0.0, 0.08, life) * (0.75 + energy);
  } else {
    float life = fract(t * (0.0022 + 0.002 * a) + b);
    m.p = home + vec3(3.0 * sin(life * 9.0 + c * 9.0), 2.0 * cos(life * 7.0 + a * 9.0), -7.0 + life * 40.0);
    m.size = 0.22 + 0.10 * c;
    m.light = smoothstep(0.0, 0.10, life) * smoothstep(1.0, 0.75, life) * (0.85 + 0.15 * sin(t * 2.0 + a * 50.0));
  }
  return m;
}

// q runs from -1 to 1 across the sprite. Returns straight (not premultiplied) alpha.
vec4 dreamMoteColour(vec2 q, vec3 tint, float kind, float light, float spin) {
  float r = dot(q, q);
  if (kind > 0.5 && kind < 1.5) {
    float turn = cos(spin * 0.7);
    vec2 s = vec2(cos(spin) * q.x - sin(spin) * q.y, sin(spin) * q.x + cos(spin) * q.y);
    s.x /= 0.25 + 0.55 * abs(turn);
    float leaf = smoothstep(0.85, 0.65, dot(s, s) + 0.35 * s.y * abs(s.x));
    return vec4(tint * (0.50 + 0.35 * abs(turn)), leaf * light);
  }
  if (kind > 2.5) {
    vec2 s = q * vec2(3.0, 2.2);
    s.x *= 1.0 + 0.20 * q.y;
    float body = smoothstep(1.0, 0.72, dot(s * s, s * s));
    vec3 paper = mix(vec3(2.0, 0.95, 0.34), vec3(1.0, 0.27, 0.10), smoothstep(-0.45, 0.45, q.y));
    float halo = exp(-r * 6.0) * smoothstep(1.0, 0.5, r) * 0.34;
    return vec4(mix(vec3(1.0, 0.42, 0.16), paper, body), max(body, halo) * light);
  }
  float core = exp(-r * 22.0), halo = exp(-r * 4.5) * smoothstep(1.0, 0.6, r);
  return vec4(mix(tint * 1.5, vec3(1.7), core * 0.55), clamp(core * 1.4 + halo * 0.42, 0.0, 1.0) * light);
}

vec4 dreamFlame(vec2 uv, float t, float energy) {
  vec2 q = vec2(uv.x * 2.0 - 1.0, uv.y);
  float rise = t * (0.62 + energy * 0.18);
  float n = DREAM_NOISE(vec2(q.x * 0.24 + 0.07 * sin(t), q.y * 0.30 - rise * 0.42)).r;
  float m = DREAM_NOISE(vec2(q.x * 0.60 + 0.4, q.y * 0.52 - rise * 0.80)).b;
  float tall = 0.72 + 0.26 * energy;
  float y = q.y / tall;
  float x = q.x + (n - 0.5) * 1.5 * y;
  float shape = (1.0 - y) * 0.62 + 0.03;
  shape *= smoothstep(-0.02, 0.16, y) * (0.62 + 0.8 * m);
  float body = smoothstep(0.0, 0.34, shape - abs(x) * (0.86 + y * 0.5));
  float heat = clamp(body * (1.25 - y * 0.85), 0.0, 1.0);
  vec3 c = mix(vec3(0.85, 0.07, 0.015), vec3(1.25, 0.30, 0.03), smoothstep(0.05, 0.45, heat));
  c = mix(c, vec3(1.9, 0.85, 0.16), smoothstep(0.45, 0.80, heat));
  c = mix(c, vec3(2.6, 1.8, 0.75), smoothstep(0.82, 1.05, heat) * (1.0 - y));
  float halo = exp(-dot(q * vec2(1.5, 1.6) - vec2(0.0, 0.55), q * vec2(1.5, 1.6) - vec2(0.0, 0.55)) * 3.0) * 0.20;
  float edge = smoothstep(1.0, 0.75, abs(q.x)) * smoothstep(1.0, 0.8, q.y) * smoothstep(0.0, 0.05, q.y);
  return vec4(mix(vec3(1.0, 0.32, 0.08), c, body), max(body, halo) * edge);
}

vec4 dreamFall(vec2 uv, vec3 p, vec3 eye, float t) {
  float drop = sqrt(uv.y) * 3.0;
  float n = DREAM_NOISE(vec2(uv.x * 0.35, drop * 0.34 - t * 0.095)).b;
  float m = DREAM_NOISE(vec2(uv.x * 0.80 + 0.3, drop * 0.20 - t * 0.070)).g;
  float side = smoothstep(0.0, 0.22 + 0.2 * uv.y, uv.x) * smoothstep(1.0, 0.78 - 0.2 * uv.y, uv.x);
  float a = side * (0.45 + 0.85 * smoothstep(0.35, 0.75, n * 0.6 + m * 0.5)) * smoothstep(1.0, 0.55, uv.y);
  vec3 c = mix(vec3(0.42, 0.46, 0.80), vec3(1.05, 1.00, 1.10), smoothstep(0.4, 0.8, n));
  return vec4(dreamHazeOver(c, p, eye), clamp(a, 0.0, 0.92));
}

// Pip moves, so his light cannot be baked: moon from ahead, afterglow behind, firelight from the hearth.
vec3 dreamFur(vec3 baked, vec3 n, vec3 p, vec3 eye, float t, float energy) {
  vec3 albedo = baked * baked;
  vec3 light = mix(vec3(0.16, 0.13, 0.26), vec3(0.30, 0.30, 0.56), n.z * 0.5 + 0.5);
  light += vec3(0.52, 0.60, 0.80) * (max(dot(n, DREAM_MOON) * 0.7 + 0.3, 0.0));
  light += vec3(0.70, 0.32, 0.22) * max(dot(n, normalize(vec3(0.9, -0.2, 0.28))), 0.0) * 0.7;
  vec3 toFire = DREAM_FIRE - p;
  float gap = length(toFire);
  light += DREAM_WARM * vec3(1.0, 1.35, 1.6) * max(dot(n, toFire / gap) * 0.75 + 0.25, 0.0) * dreamFlicker(t) * (5.2 + energy * 5.0) / (1.0 + gap * gap);
  vec3 view = normalize(eye - p);
  float rim = pow(1.0 - max(dot(n, view), 0.0), 3.0);
  return albedo * light + rim * (vec3(0.16, 0.20, 0.34) * max(n.z + 0.4, 0.0));
}
