#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#include <dream/vertex.glsl>
void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  vec3 p = toDream((g_PrimitiveUniform.worldFromObject * vec4(app.position, 1.0)).xyz);
  p.z += dreamSwell(p.xy, dreamTime()) * smoothstep(80.0, 30.0, length(p.xy));
  dreamFinish(app, toWorld(p), app.normal, app.uv, color);
}
