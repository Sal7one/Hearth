plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("com.meta.spatial.plugin") version "0.15.0"
}

kotlin { jvmToolchain(17) }

android {
    namespace = "com.sal7one.hearth.quest"
    compileSdk = 36
    ndkVersion = "27.0.12077973" // glslc for the dream shaders
    defaultConfig {
        applicationId = "com.sal7one.hearth.quest"
        minSdk = 34
        targetSdk = 34
        versionCode = 9
        versionName = "0.7.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    flavorDimensions += "services"
    productFlavors {
        create("offline") { dimension = "services" }
        create("connected") {
            dimension = "services"
            applicationIdSuffix = ".connected"
        }
    }
    sourceSets["connected"].java.srcDir(rootProject.file("android-shared/src/main/kotlin"))
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging.resources.excludes += setOf("META-INF/LICENSE", "/META-INF/{AL2.0,LGPL2.1}")
    // Keep the CPU fallback chain for both Q8 adapters, including on headsets without I8MM.
    packaging.jniLibs.keepDebugSymbols += setOf(
        "**/libhearth_parakeet.so", "**/libhearth_transcribe_cpp.so", "**/libhearth_transcribe_cpp_dotprod.so",
        "**/libhearth_transcribe_cpp_i8mm_q8.so", "**/libhearth_nemotron.so",
        "**/libhearth_nemotron_dotprod.so", "**/libhearth_nemotron_i8mm_q8.so",
    )
    packaging.jniLibs.excludes += setOf(
        "**/libhearth_tinyasr*.so", "**/libhearth_tstt.so",
        "**/libhearth_audar*.so", "**/libhearth_owsm*.so",
        "**/libhearth_qwen*.so", "**/libhearth_transcribepsy*.so", "**/libhearth_whisper*.so",
        "**/libhearth_*_vulkan.so", "**/libhearth_*_opencl.so", "**/libtransiber_translation*.so",
    )
    androidResources.noCompress += listOf("bin")
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("demo"))
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
            it.systemProperty("hearth.live.models", providers.gradleProperty("questLiveModels").orElse("false").get())
        }
    }
}

// Every dream material names its shader in the glTF extras. Sources live beside the Kotlin.
spatial {
    allowUsageDataCollection.set(false)
    shaders { sources.add(project.layout.projectDirectory.dir("src/shaders")) }
}
// The plugin looks for the SDK in debugCompileClasspath, which a project with flavors does not have.
val spatialVersion = "0.15.0"
val spatialArchive = configurations.detachedConfiguration(dependencies.create("com.meta.spatial:meta-spatial-sdk:$spatialVersion@aar"))
tasks.named<com.meta.spatial.plugin.shaders.FindLibraryTask>("findLibraryTask") { resolvedClasspathFiles.from(spatialArchive) }

val demoAssets by tasks.registering(Sync::class) {
    from(rootProject.file("docs/handoff/quest-3/session.jsonl"))
    into(layout.buildDirectory.dir("demo"))
}
// Model weights are optional local build inputs. Never fetch from Gradle or from a running APK.
if (providers.gradleProperty("questLiveModels").orNull == "true") {
    val model = rootProject.file("build/quest-models")
    val speech = "vosk-model-small-en-us-0.15"
    val translation = "ct2-small100-int8"
    val components = listOf("model.bin", "config.json", "sentencepiece.bpe.model", "shared_vocabulary.json")
    val liveAssets by tasks.registering(Sync::class) {
        from(model) {
            include(components.map { "$translation/$it" })
            include("$speech/README", "$speech/am/**", "$speech/conf/**", "$speech/graph/**", "$speech/ivector/**")
        }
        into(layout.buildDirectory.dir("liveAssets"))
    }
    val verifyLiveAssets by tasks.registering {
        doLast {
            check(components.all { model.resolve("$translation/$it").isFile } && model.resolve("$speech/am/final.mdl").isFile) {
                "Run python quest/tools/prepare_live_model.py before using -PquestLiveModels=true"
            }
        }
    }
    liveAssets.configure { dependsOn(verifyLiveAssets) }
    android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("liveAssets"))
    tasks.named("preBuild") { dependsOn(liveAssets) }
}
tasks.named("preBuild") { dependsOn(demoAssets) }

dependencies {
    implementation(libs.kotlinx.serialization.json)
    "connectedImplementation"(libs.okhttp)
    implementation(project(":hearth-core"))
    implementation(project(":common-jni"))
    for (suffix in listOf("", "-toolkit", "-vr", "-compose", "-mruk")) {
        implementation("com.meta.spatial:meta-spatial-sdk$suffix:$spatialVersion")
    }
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    implementation("androidx.compose.material:material-icons-extended")
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation(libs.androidx.ui.test.junit4)
}
