import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// CI supplies a monotonically increasing versionCode for every generated build.
// Local builds remain installable, but should use the CI release artifact for updates.
val voxoVersionCode = System.getenv("VOXO_VERSION_CODE")?.toIntOrNull()
    ?: System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    ?: 5
val voxoVersionName = System.getenv("VOXO_VERSION_NAME")
    ?.takeIf { it.isNotBlank() }
    ?: "1.2.1"

// Release signing material is provided only through GitHub Actions secrets.
// Never commit the keystore or its passwords to the repository.
val voxoKeystorePath = System.getenv("VOXO_KEYSTORE_PATH").orEmpty()
val voxoKeystorePassword = System.getenv("VOXO_KEYSTORE_PASSWORD").orEmpty()
val voxoKeyAlias = System.getenv("VOXO_KEY_ALIAS").orEmpty()
val voxoKeyPassword = System.getenv("VOXO_KEY_PASSWORD").orEmpty()
val hasVoxoReleaseSigning = voxoKeystorePath.isNotBlank() &&
    voxoKeystorePassword.isNotBlank() &&
    voxoKeyAlias.isNotBlank() &&
    voxoKeyPassword.isNotBlank() &&
    File(voxoKeystorePath).isFile

android {
    namespace = "com.alad.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.alad.app"
        minSdk = 29
        targetSdk = 34
        versionCode = voxoVersionCode
        versionName = voxoVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            if (hasVoxoReleaseSigning) {
                storeFile = file(voxoKeystorePath)
                storePassword = voxoKeystorePassword
                keyAlias = voxoKeyAlias
                keyPassword = voxoKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // Once the permanent key is configured, debug and release APKs
            // share the same signer so either build can update the installed app.
            if (hasVoxoReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasVoxoReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    ndkVersion = "29.0.14206865"
    defaultConfig {
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_shared")
                targets += listOf(
                    "voxnexus_mt_jni",
                    "eurollm_jni",
                    "ggml-cpu-android_armv8.0_1",
                    "ggml-cpu-android_armv8.2_1",
                    "ggml-cpu-android_armv8.2_2",
                    "ggml-cpu-android_armv8.6_1",
                    "ggml-cpu-android_armv9.0_1",
                    "ggml-cpu-android_armv9.2_1",
                    "ggml-cpu-android_armv9.2_2"
                )
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {

    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-service:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    
    // Compose
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    
    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    
    // DataStore (Standard Preferences)
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // OkHttp for the existing online WebSocket path (unchanged).
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Legacy Vosk remains as a compatibility fallback for previously imported models.
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")

    // sherpa-onnx runs the VoxNexus English ASR ONNX export and multilingual Whisper Base locally.
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.4")

    // Accompanist for Permissions (if needed)
    implementation("com.google.accompanist:accompanist-permissions:0.34.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.02.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
