plugins { id("com.android.library") }

val kit = rootProject.file("third_party/translate-kit/android/translate-kit")
android {
    namespace = "io.github.marcosholgado.translatekit"
    compileSdk = 36
    ndkVersion = "29.0.14206865"
    defaultConfig {
        minSdk = 28
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DTRANSLATEKIT_WITH_ENGINE=ON", "-DANDROID_STL=c++_shared")
                targets += "translate-kit"
            }
        }
    }
    sourceSets["main"].java.srcDir(kit.resolve("src/main/java"))
    externalNativeBuild {
        cmake {
            path = kit.resolve("CMakeLists.txt")
            version = "3.31.6"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
