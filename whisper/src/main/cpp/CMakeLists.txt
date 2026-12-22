# Builds one JNI library that statically links whisper.cpp + ggml.
# Gradle builds this file twice with different CS_LIB_NAME / CS_ARM_ARCH values
# (see whisper/build.gradle.kts and whisper-fast/build.gradle.kts).
cmake_minimum_required(VERSION 3.22)
project(voiceflow_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if (NOT CS_LIB_NAME)
    set(CS_LIB_NAME voiceflow_whisper)
endif()
if (NOT CS_ARM_ARCH)
    set(CS_ARM_ARCH armv8-a)
endif()

get_filename_component(WHISPER_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp" ABSOLUTE)
if (NOT EXISTS "${WHISPER_ROOT}/include/whisper.h")
    message(FATAL_ERROR "whisper.cpp not found at ${WHISPER_ROOT}. Run: git submodule update --init --depth 1")
endif()

# Inference must be fast even in debug APKs, otherwise live transcription cannot keep up.
add_compile_options(-O3 -DNDEBUG -ffunction-sections -fdata-sections)

set(BUILD_SHARED_LIBS      OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS   OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE            OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP            OFF CACHE BOOL "" FORCE)   # NDK OpenMP would need libomp.so packaged
set(GGML_BACKEND_DL        OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH      "${CS_ARM_ARCH}" CACHE STRING "" FORCE)

add_subdirectory("${WHISPER_ROOT}" whisper.cpp EXCLUDE_FROM_ALL)

add_library(${CS_LIB_NAME} SHARED jni.cpp)
target_compile_options(${CS_LIB_NAME} PRIVATE -march=${CS_ARM_ARCH})
target_link_libraries(${CS_LIB_NAME} PRIVATE whisper log android)
target_link_options(${CS_LIB_NAME} PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
