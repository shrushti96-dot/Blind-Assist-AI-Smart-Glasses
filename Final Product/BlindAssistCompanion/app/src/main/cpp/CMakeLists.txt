cmake_minimum_required(VERSION 3.22.1)

project(neuroedge_whisper LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(WHISPER_DIR "${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp")
set(GGML_DIR "${WHISPER_DIR}/ggml")

# Force static ggml build so everything links into one 16 KB aligned JNI library.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)

add_subdirectory("${GGML_DIR}" ggml EXCLUDE_FROM_ALL)

set(TARGET_NAME neuroedge_whisper)

add_library(
    ${TARGET_NAME}
    SHARED
    whisper_jni.cpp
    "${WHISPER_DIR}/src/whisper.cpp"
    "${WHISPER_DIR}/src/aneforge/whisper-aneforge.cpp"
)

target_include_directories(
    ${TARGET_NAME}
    PRIVATE
    "${WHISPER_DIR}"
    "${WHISPER_DIR}/src"
    "${WHISPER_DIR}/include"
    "${GGML_DIR}/include"
    "${GGML_DIR}/src"
    "${GGML_DIR}/src/ggml-cpu"
)

target_compile_definitions(
    ${TARGET_NAME}
    PRIVATE
    GGML_USE_CPU
    WHISPER_VERSION="1.9.6"
)

set(NEUROEDGE_OPT_FLAGS
    -O3
    -ffunction-sections
    -fdata-sections
)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    list(APPEND NEUROEDGE_OPT_FLAGS -march=armv8.2-a+fp16)
endif()

target_compile_options(${TARGET_NAME} PRIVATE ${NEUROEDGE_OPT_FLAGS})
target_compile_options(${TARGET_NAME} PRIVATE -fvisibility=hidden -fvisibility-inlines-hidden)

foreach(ggml_tgt IN ITEMS ggml ggml-base ggml-cpu)
    if(TARGET ${ggml_tgt})
        target_compile_options(${ggml_tgt} PRIVATE ${NEUROEDGE_OPT_FLAGS})
    endif()
endforeach()

# Android 15/16 16 KB page-size ELF alignment requirement.
target_link_options(
    ${TARGET_NAME}
    PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,--gc-sections
)

find_library(LOG_LIB log)
find_package(Threads REQUIRED)

target_link_libraries(
    ${TARGET_NAME}
    PRIVATE
    ggml
    Threads::Threads
    ${LOG_LIB}
    android
)
