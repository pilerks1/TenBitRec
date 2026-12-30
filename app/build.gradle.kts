import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val appVersionCode = 5
val appVersionName = "v0.1.3-beta"

android {
    namespace = "com.pilerks1.tenbitrec"
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.pilerks1.tenbitrec"
        minSdk = 30         // CameraX offers 10-bit HDR only on API 33+; older devices record 8-bit SDR
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "CAMERAX_VERSION", "\"${libs.versions.cameraX.get()}\"")
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_shared"
                targets += "engine_android"
                // Only the engine is limited to arm64. ndk.abiFilters would also drop the other ABIs of CameraX's libraries.
                abiFilters += "arm64-v8a"
            }
        }
    }

    buildTypes {
        release {
            // This is for your final app uploaded to the Play Store
            isMinifyEnabled = true
            isShrinkResources = true // Shrinks code and resources
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    jvmToolchain(17)
}

// Keep symbols outside build/ so clean does not remove diagnostics for shipped versions.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val archiveMapping = tasks.register<Copy>("archiveReleaseMapping") {
            from(variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE))
            // The engine with its debug symbols, for reading native crashes.
            from(variant.artifacts.get(SingleArtifact.MERGED_NATIVE_LIBS)) { include("**/libtenbitrec_engine.so") }
            into(rootProject.layout.projectDirectory.dir("release-diagnostics/$appVersionCode-$appVersionName"))
        }
        tasks.named { it == "assembleRelease" || it == "bundleRelease" }.configureEach {
            dependsOn(archiveMapping)
        }
    }
}

dependencies {

    // AndroidX Core & Lifecycle
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose UI
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.ui.tooling)

    // CameraX & Permissions
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.compose)
    implementation(libs.kotlinx.coroutines.guava)

}
