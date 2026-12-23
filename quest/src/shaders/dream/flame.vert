#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/vertex.glsl>
void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  vec3 world = toWorld(DREAM_FIRE - vec3(0.0, 0.0, 0.38));
  vec3 look = getEyeCenter() - world;
  look = normalize(vec3(look.x, 0.0, look.z));
  vec3 side = cross(vec3(0.0, 1.0, 0.0), look);
  float grow = smoothstep(0.0, 1.5, dreamInside(DREAM_FIRE, dreamReveal()));
  world += (side * (app.uv.x - 0.5) * 1.15 + vec3(0.0, app.uv.y * 1.5, 0.0) + look * 0.10) * grow;
  dreamFinish(app, world, app.normal, app.uv, color);
}
