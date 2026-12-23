#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/vertex.glsl>
void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  mat4 model = dreamModel(app);
  vec3 p = toDream((model * vec4(app.position, 1.0)).xyz);
  vec3 at = toDream(g_PrimitiveUniform.worldFromObject[3].xyz);
  p.z += 0.05 * sin(dreamTime() * 0.55 + at.x * 3.0 + at.y * 2.0);
  p.x += 0.02 * sin(dreamTime() * 0.42 + at.y * 5.0);
  p = dreamArrive(p, dreamReveal());
  dreamFinish(app, toWorld(p), normalize((model * vec4(app.normal, 0.0)).xyz), app.uv, color);
}
