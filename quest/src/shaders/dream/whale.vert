#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/vertex.glsl>
void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  mat4 model = dreamModel(app);
  vec3 world = (model * vec4(app.position, 1.0)).xyz;
  // uv.y runs from nose (0) to fluke (1). uv.x marks the flippers.
  float along = app.uv.y;
  float beat = dreamTime() * 0.62;
  world.y += sin(beat - along * 2.6) * along * along * 1.5 + sin(beat * 0.5) * 0.35;
  world.y += sin(beat * 0.8 - 0.7) * app.uv.x * 1.5;
  dreamFinish(app, world, normalize((model * vec4(app.normal, 0.0)).xyz), app.uv, color);
}
