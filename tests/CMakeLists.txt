cmake_minimum_required(VERSION 3.22)
project(neurocore_tests LANGUAGES CXX)

enable_testing()

add_executable(neurocore_association_tests
    brain_association_roundtrip.cpp
    ../core/src/brain.cpp
)
target_include_directories(neurocore_association_tests PRIVATE ../core/include)
target_compile_features(neurocore_association_tests PRIVATE cxx_std_20)
target_compile_options(neurocore_association_tests PRIVATE -Wall -Wextra -Wpedantic)

add_test(NAME neurocore_association_roundtrip COMMAND neurocore_association_tests)

add_executable(neurocore_auditory_tests
    auditory_encoder_test.cpp
    ../core/src/auditory_encoder.cpp
)
target_include_directories(neurocore_auditory_tests PRIVATE ../core/include)
target_compile_features(neurocore_auditory_tests PRIVATE cxx_std_20)
target_compile_options(neurocore_auditory_tests PRIVATE -Wall -Wextra -Wpedantic)

add_test(NAME neurocore_auditory_encoder COMMAND neurocore_auditory_tests)

add_executable(neurocore_visual_tests
    visual_encoder_test.cpp
    ../core/src/visual_encoder.cpp
)
target_include_directories(neurocore_visual_tests PRIVATE ../core/include)
target_compile_features(neurocore_visual_tests PRIVATE cxx_std_20)
target_compile_options(neurocore_visual_tests PRIVATE -Wall -Wextra -Wpedantic)

add_test(NAME neurocore_visual_encoder COMMAND neurocore_visual_tests)

add_executable(neurocore_subword_segmenter_tests
    subword_segmenter_test.cpp
    ../core/src/subword_segmenter.cpp
)
target_include_directories(neurocore_subword_segmenter_tests PRIVATE ../core/include)
target_compile_features(neurocore_subword_segmenter_tests PRIVATE cxx_std_20)
target_compile_options(neurocore_subword_segmenter_tests PRIVATE -Wall -Wextra -Wpedantic)
add_test(NAME neurocore_subword_segmenter COMMAND neurocore_subword_segmenter_tests)

add_executable(neurocore_learning_cortex_tests
    learning_cortex_test.cpp
    ../core/src/learning_cortex.cpp
)
target_include_directories(neurocore_learning_cortex_tests PRIVATE ../core/include)
target_compile_features(neurocore_learning_cortex_tests PRIVATE cxx_std_20)
target_compile_options(neurocore_learning_cortex_tests PRIVATE -Wall -Wextra -Wpedantic)
add_test(NAME neurocore_learning_cortex COMMAND neurocore_learning_cortex_tests)

add_executable(neurocore_voice_synth_tests
    voice_synth_test.cpp
    ../core/src/voice_synth.cpp
)
target_include_directories(neurocore_voice_synth_tests PRIVATE ../core/include)
target_compile_features(neurocore_voice_synth_tests PRIVATE cxx_std_20)
target_compile_options(neurocore_voice_synth_tests PRIVATE -Wall -Wextra -Wpedantic)
add_test(NAME neurocore_voice_synthesis COMMAND neurocore_voice_synth_tests)


# Manual benchmark target; deliberately not registered with CTest.
add_executable(neurocore_benchmark
    neurocore_benchmark.cpp
    ../core/src/brain.cpp
    ../core/src/visual_encoder.cpp
)
target_include_directories(neurocore_benchmark PRIVATE ../core/include)
target_compile_features(neurocore_benchmark PRIVATE cxx_std_20)
target_compile_options(neurocore_benchmark PRIVATE -Wall -Wextra -Wpedantic)
