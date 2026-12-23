#include <data/shaders/metaSpatialSdkFragmentBase.glsl>
#include <data/shaders/common.glsl>
#define DREAM_NOISE(uv) texture(albedoSampler, (uv))
#include <dream/core.glsl>
vec4 dreamFragAxes() {
  vec4 axes = g_MaterialUniform.emissiveFactor;
  return dot(axes.xy, axes.xy) < 0.5 ? vec4(0.0, 1.0, 1.0, 0.0) : axes;
}
vec3 dreamEye() {
  vec3 w = getEyeCenter();
  vec4 a = dreamFragAxes();
  vec2 from = w.xz - g_MaterialUniform.matParams.zw;
  return vec3(dot(from, a.zw), dot(from, a.xy), w.y);
}
float dreamTime() { return g_ViewUniform.moduloTime.z; }
float dreamReveal() { return g_MaterialUniform.matParams.x; }
float dreamEnergy() { return g_MaterialUniform.matParams.y; }
