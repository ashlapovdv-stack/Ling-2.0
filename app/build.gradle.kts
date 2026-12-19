import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val prepareLauncherIcon = tasks.register("prepareLauncherIcon") {
    val encodedIcon = layout.projectDirectory.file("src/main/launcher_icon.b64")
    val outputIcon = layout.projectDirectory.file("src/main/res/mipmap-nodpi/ling_launcher_v3.webp")

    inputs.file(encodedIcon)
    outputs.file(outputIcon)

    doLast {
        val outputFile = outputIcon.asFile
        outputFile.parentFile.mkdirs()
        val encoded = encodedIcon.asFile.readText().filterNot { it.isWhitespace() }
        outputFile.writeBytes(Base64.getDecoder().decode(encoded))
    }
}

android {
    namespace = "com.ling20.translator"
    compileSdk = 36
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.ling20.translator"
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 41
        versionName = "0.2.1"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DBUILD_SHARED_LIBS=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_CURL=OFF",
                    "-DLLAMA_OPENSSL=OFF",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_LLAMAFILE=OFF",
                    "-DGGML_BACKEND_DL=OFF"
                )
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    packaging {
        // Compress native libraries for direct APK delivery with the speech model.
        jniLibs.useLegacyPackaging = true
        jniLibs.pickFirsts += "**/libc++_shared.so"
        resources {
            excludes += "DebugProbesKt.bin"
        }
    }

    val stableDebugKeystore = file("ling-debug.keystore")
    signingConfigs {
        getByName("debug") {
            if (stableDebugKeystore.exists()) {
                storeFile = stableDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    testBuildType = "optimized"
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("optimized") {
            initWith(getByName("release"))
            proguardFile("optimized-test-keep.pro")
            matchingFallbacks += "release"
            // Test updates must install over earlier builds of Ling.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

val prepareSpeechModels = tasks.register<Exec>("prepareSpeechModels") {
    val script = rootProject.file("tools/prepare_speech.py")
    inputs.file(script)
    outputs.files(listOf("ggml-tiny-q5_1.bin", "ggml-silero-v6.2.0.bin")
        .map { file("src/main/assets/models/$it") })
    val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
    commandLine(python, script.absolutePath)
}

val preparePhotoModels = tasks.register<Exec>("preparePhotoModels") {
    val script = rootProject.file("tools/prepare_ocr.py")
    inputs.file(script)
    val weights = listOf("ch_PP-OCRv5_det_mobile", "eslav_PP-OCRv5_rec_mobile", "ch_PP-OCRv5_rec_mobile")
    outputs.files(weights.map { file("src/main/assets/models/$it.onnx") })
    val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
    commandLine(python, script.absolutePath)
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(preparePhotoModels, prepareSpeechModels)
}

tasks.named("preBuild").configure {
    dependsOn(preparePhotoModels, prepareSpeechModels)
    dependsOn(prepareLauncherIcon)
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Resources") }.configureEach {
    dependsOn(prepareLauncherIcon)
}

dependencies {
    implementation(project(":bergamot"))
    val composeBom = platform("androidx.compose:compose-bom:2025.08.00")
    implementation(composeBom)

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    val cameraX = "1.6.2"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.21.1")
    implementation("org.opencv:opencv:4.12.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
