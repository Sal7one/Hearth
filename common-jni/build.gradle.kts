plugins { alias(libs.plugins.android.library); alias(libs.plugins.kotlin.android) }

val activeHearthAbis = rootProject.extra["hearthActiveAbis"] as List<String>
android {
 namespace = "com.sal7one.common_jni"
 compileSdk = 36
 ndkVersion = "27.0.12077973"
 // These checked-in plugins are already stripped. Keep their recorded SHA-256.
 packaging.jniLibs.keepDebugSymbols += setOf(
  "**/libhearth_parakeet.so", "**/libhearth_tstt.so",
  "**/libhearth_nemotron_i8mm_q8.so", "**/libhearth_transcribe_cpp_i8mm_q8.so",
 )
 defaultConfig {
  minSdk = 28
  // The self-instrumenting library test APK must also declare a modern target.
  targetSdk = 36
  testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  ndk { abiFilters += activeHearthAbis }
  externalNativeBuild { cmake { abiFilters += activeHearthAbis; arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON") } }
  consumerProguardFiles("consumer-rules.pro")
 }
 externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
androidComponents.onVariants { variant ->
 // The shared runtime AAR owns ORT for consumers. The self-instrumenting
 // library test APK still needs its own copy to resolve libcommon_jni.so.
 variant.packaging.jniLibs.testOnly.add("**/libonnxruntime.so")
}
kotlin { jvmToolchain(17) }
dependencies {
 api(project(":hearth-core"))
 implementation(project(":hearth-onnx-runtime"))
 implementation("androidx.core:core-ktx:1.17.0")
 implementation("androidx.documentfile:documentfile:1.1.0")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20231013")
}
