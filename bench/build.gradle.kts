plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Build with: ./gradlew -PhearthBench=true -PhearthAbis=arm64-v8a :bench:assembleRelease
val variants = rootProject.layout.buildDirectory.dir("bench/jniLibs")

android {
    namespace = "com.sal7one.hearth.bench"
    compileSdk = 36
    ndkVersion = "27.0.12077973"
    defaultConfig {
        applicationId = "com.sal7one.hearth.bench"
        minSdk = 28
        targetSdk = 36
        versionCode = 3
        versionName = "2.1"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON") } }
    }
    buildTypes {
        // Signed like the QA builds: a local measuring tool, not a published app.
        release { signingConfig = signingConfigs.getByName("debug") }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    sourceSets["main"].jniLibs.srcDir(variants)
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("clips"))
    sourceSets["main"].java.srcDir(layout.buildDirectory.dir("generated/publishers"))
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs.useLegacyPackaging = true // Same extraction as Hearth, so libraries load by name.
        // The app's ONNX engines share libhearth_qwen and use the bundled ONNX Runtime.
        jniLibs.keepDebugSymbols += setOf("**/libhearth_*.so", "**/libtransiber_translation*.so", "**/libonnxruntime.so", "**/libvosk.so")
        jniLibs.excludes += "**/libtransiber_ct2.so"
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}
kotlin { jvmToolchain(17) }

// Use the Android installer's source pins, path rules, expansion limits and manifest checks.
val publishers by tasks.registering(Sync::class) {
    from(rootProject.file("app/src/main/java/com/sal7one/transiber/models")) {
        include("SpeechDownloads.kt", "PublisherSpeechPackage.kt", "VoskPublisherPackage.kt")
    }
    into(layout.buildDirectory.dir("generated/publishers"))
}
val clips by tasks.registering(Sync::class) {
    from(rootProject.file("app/src/main/assets/benchmark")) { include("audio/en/*.wav", "benchmark-suite.json", "LICENSE.txt") }
    into(layout.buildDirectory.dir("clips"))
}
val checkVariants by tasks.registering {
    doLast {
        check(variants.get().dir("arm64-v8a").file("libhearth_bench_translation_baseline.so").asFile.isFile) {
            "Run python bench/build_libraries.py first; it builds the engine variants this app compares."
        }
    }
}
tasks.named("preBuild") { dependsOn(clips, publishers, checkVariants) }

dependencies {
    implementation(project(":common-jni"))
    implementation(project(":hearth-core"))
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20231013")
}
