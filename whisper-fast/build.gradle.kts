// Native-only module: the same C++ bridge as :whisper, compiled for ARMv8.2 with dotprod + fp16.
// WhisperNative.kt loads this library when /proc/cpuinfo reports those features.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.voiceflow.whisper.fast"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 31
        ndk { abiFilters.add("arm64-v8a") }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DCS_LIB_NAME=voiceflow_whisper_v82", "-DCS_ARM_ARCH=armv8.2-a+dotprod+fp16", "-DANDROID_STL=c++_static")
                targets += "voiceflow_whisper_v82"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../whisper/src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}
