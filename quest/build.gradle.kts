plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.sal7one.hearth.quest"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.sal7one.hearth.quest"
        minSdk = 34
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging.resources.excludes += setOf("META-INF/LICENSE", "/META-INF/{AL2.0,LGPL2.1}")
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("demo"))
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
        }
    }
}

val demoAssets by tasks.registering(Sync::class) {
    from(rootProject.file("docs/handoff/quest-3/session.jsonl"))
    into(layout.buildDirectory.dir("demo"))
}
tasks.named("preBuild") { dependsOn(demoAssets) }

dependencies {
    implementation(project(":hearth-core"))
    val spatial = "0.15.0"
    for (suffix in listOf("", "-toolkit", "-vr", "-compose", "-mruk")) {
        implementation("com.meta.spatial:meta-spatial-sdk$suffix:$spatial")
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
