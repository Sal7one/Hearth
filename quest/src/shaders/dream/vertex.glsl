// Vertex scaffolding for the headset. Each shader defines dreamPlace(), which works in dream space.
#include <data/shaders/metaSpatialSdkVertexBase.glsl>

#define DREAM_NOISE(uv) textureLod(albedoSampler, (uv), 0.0)
layout (set = 3, binding = 1) uniform sampler2D albedoSampler;
#include <dream/core.glsl>

// Kotlin measures the loaded model's own markers, so an importer that mirrors an axis cannot turn
// the world around: emissiveFactor = (ahead.x, ahead.z, right.x, right.z) and
// matParams = (reveal, energy, origin.x, origin.z), the floor point the wearer woke up on.
vec4 dreamAxes() {
  vec4 axes = g_MaterialUniform.emissiveFactor;
  return dot(axes.xy, axes.xy) < 0.5 ? vec4(0.0, 1.0, 1.0, 0.0) : axes;
}
vec3 toDream(vec3 w) {
  vec4 a = dreamAxes();
  vec2 from = w.xz - g_MaterialUniform.matParams.zw;
  return vec3(dot(from, a.zw), dot(from, a.xy), w.y);
}
vec3 toWorld(vec3 d) {
  vec4 a = dreamAxes();
  vec2 flat_ = d.x * a.zw + d.y * a.xy + g_MaterialUniform.matParams.zw;
  return vec3(flat_.x, d.z, flat_.y);
}
float dreamTime() { return g_ViewUniform.moduloTime.z; }
float dreamReveal() { return g_MaterialUniform.matParams.x; }
float dreamEnergy() { return g_MaterialUniform.matParams.y; }

void dreamFinish(App2VertexUnpacked app, vec3 world, vec3 normal, vec2 uv, vec4 tint) {
  vertexOut.color = tint;
  vertexOut.albedoCoord = uv;
  vertexOut.roughnessMetallicCoord = vec2(0.0);
  vertexOut.emissiveCoord = vec2(0.0);
  vertexOut.occlusionCoord = vec2(0.0);
  vertexOut.normalCoord = vec2(0.0);
  vertexOut.lighting = vec3(0.0);
#if VERTEX_FORMAT_TWOUV_TANGENT == 1
  vertexOut.tangent = app.tangent;
#endif
  vertexOut.worldNormal = normal;
  vertexOut.worldPosition = toDream(world);
  gl_Position = getClipFromWorld() * vec4(world, 1.0);
  postprocessPosition(gl_Position);
}

mat4 dreamModel(App2VertexUnpacked app) {
#if VERTEX_FORMAT_SKINNED == 1
  return g_PrimitiveUniform.worldFromObject * (
      g_StorageBuffer.skinningMatrices[app.jointIndices[0]] * app.jointWeights[0]
    + g_StorageBuffer.skinningMatrices[app.jointIndices[1]] * app.jointWeights[1]
    + g_StorageBuffer.skinningMatrices[app.jointIndices[2]] * app.jointWeights[2]
    + g_StorageBuffer.skinningMatrices[app.jointIndices[3]] * app.jointWeights[3]);
#else
  return g_PrimitiveUniform.worldFromObject;
#endif
}
