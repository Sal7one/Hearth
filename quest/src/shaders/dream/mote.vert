#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/vertex.glsl>
void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  // uv = seed + corner. All four corners share one position.
  float seed = floor(app.uv.x);
  vec2 q = (vec2(fract(app.uv.x), app.uv.y) - 0.5) * 4.0;
  float kind = floor(color.a * 4.0);
  vec3 home = toDream((g_PrimitiveUniform.worldFromObject * vec4(app.position, 1.0)).xyz);
  DreamMote m = dreamMote(home, seed, kind, dreamTime(), dreamEnergy());
  vec3 world = toWorld(m.p);
  vec3 look = normalize(getEyeCenter() - world);
  vec3 side = normalize(cross(vec3(0.0, 1.0, 0.0), look));
  world += (side * q.x + cross(look, side) * q.y) * m.size * 2.0;
  float shown = smoothstep(0.0, 1.0, dreamInside(m.p, dreamReveal()));
  dreamFinish(app, world, vec3(kind, m.light * shown, m.spin), q, color);
}
