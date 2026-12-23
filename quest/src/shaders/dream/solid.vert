#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/vertex.glsl>
void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  mat4 model = dreamModel(app);
  vec3 p = toDream((model * vec4(app.position, 1.0)).xyz);
  p = dreamSway(p, app.uv.y, dreamTime());
  p = dreamArrive(p, dreamReveal());
  dreamFinish(app, toWorld(p), normalize((model * vec4(app.normal, 0.0)).xyz), app.uv, color);
}
