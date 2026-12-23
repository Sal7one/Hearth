#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/vertex.glsl>
void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  vec3 world = (g_PrimitiveUniform.worldFromObject * vec4(app.position, 1.0)).xyz;
  dreamFinish(app, world, app.normal, app.uv, color);
}
