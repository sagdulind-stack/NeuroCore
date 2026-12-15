cmake_minimum_required(VERSION 3.22.1)
project(neurocore LANGUAGES C CXX)

include(FetchContent)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
if(ANDROID AND ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
endif()

FetchContent_Declare(llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG v1.1.1
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(llama_cpp)

add_library(neurocore SHARED
    src/brain.cpp
    src/auditory_encoder.cpp
    src/visual_encoder.cpp
    src/voice_synth.cpp
    src/subword_segmenter.cpp
    src/learning_cortex.cpp
    src/jni_bridge.cpp
    src/offline_teacher_jni.cpp
    src/neuro_language_model_jni.cpp
)
target_include_directories(neurocore PUBLIC include)
target_compile_features(neurocore PUBLIC cxx_std_20)
target_compile_options(neurocore PRIVATE -Wall -Wextra -Wpedantic)
find_library(log-lib log)
target_link_libraries(neurocore PRIVATE ${log-lib} llama)
