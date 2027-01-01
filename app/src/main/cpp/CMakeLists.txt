cmake_minimum_required(VERSION 3.22.1)
project("llama_android")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Pinned upstream ggml-org/llama.cpp revision with full Qwen3.5 (qwen35/qwen35moe + Gated DeltaNet) support
set(LLAMA_CPP_COMMIT "2698071151b050402ec2af3096b1c3669271e95a")
set(LLAMA_CPP_SHORT_REV "2698071")

set(LOCAL_LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")
set(FETCHED_LLAMA_DIR "${CMAKE_CURRENT_BINARY_DIR}/llama_src")
set(FETCHED_REV_FILE "${FETCHED_LLAMA_DIR}/.llama_rev")

if(EXISTS "${LOCAL_LLAMA_DIR}/CMakeLists.txt")
    set(LLAMA_CPP_DIR "${LOCAL_LLAMA_DIR}")
else()
    set(NEED_FETCH TRUE)
    if(EXISTS "${FETCHED_LLAMA_DIR}/CMakeLists.txt" AND EXISTS "${FETCHED_REV_FILE}")
        file(READ "${FETCHED_REV_FILE}" CURRENT_FETCHED_REV)
        string(STRIP "${CURRENT_FETCHED_REV}" CURRENT_FETCHED_REV)
        if(CURRENT_FETCHED_REV STREQUAL "${LLAMA_CPP_COMMIT}")
            set(NEED_FETCH FALSE)
        endif()
    endif()

    if(NEED_FETCH)
        find_package(Git REQUIRED)
        message(STATUS "Fetching upstream llama.cpp (${LLAMA_CPP_SHORT_REV}) into ${FETCHED_LLAMA_DIR}...")
        file(REMOVE_RECURSE "${FETCHED_LLAMA_DIR}")
        file(MAKE_DIRECTORY "${FETCHED_LLAMA_DIR}")
        execute_process(
            COMMAND "${GIT_EXECUTABLE}" init
            WORKING_DIRECTORY "${FETCHED_LLAMA_DIR}"
            RESULT_VARIABLE GIT_INIT_RES
        )
        execute_process(
            COMMAND "${GIT_EXECUTABLE}" remote add origin https://github.com/ggml-org/llama.cpp.git
            WORKING_DIRECTORY "${FETCHED_LLAMA_DIR}"
            RESULT_VARIABLE GIT_REMOTE_RES
        )
        execute_process(
            COMMAND "${GIT_EXECUTABLE}" fetch --depth 1 origin "${LLAMA_CPP_COMMIT}"
            WORKING_DIRECTORY "${FETCHED_LLAMA_DIR}"
            RESULT_VARIABLE GIT_FETCH_RES
        )
        if(GIT_FETCH_RES EQUAL 0)
            execute_process(
                COMMAND "${GIT_EXECUTABLE}" checkout --detach FETCH_HEAD
                WORKING_DIRECTORY "${FETCHED_LLAMA_DIR}"
                RESULT_VARIABLE LLAMA_CLONE_RES
            )
        else()
            file(REMOVE_RECURSE "${FETCHED_LLAMA_DIR}")
            execute_process(
                COMMAND "${GIT_EXECUTABLE}" clone --depth 1 https://github.com/ggml-org/llama.cpp.git "${FETCHED_LLAMA_DIR}"
                RESULT_VARIABLE LLAMA_CLONE_RES
            )
        endif()
        if(NOT LLAMA_CLONE_RES EQUAL 0 OR NOT EXISTS "${FETCHED_LLAMA_DIR}/CMakeLists.txt")
            message(FATAL_ERROR "Failed to fetch llama.cpp source into ${FETCHED_LLAMA_DIR}. Check network access or place llama.cpp at ${LOCAL_LLAMA_DIR}.")
        endif()
        file(WRITE "${FETCHED_REV_FILE}" "${LLAMA_CPP_COMMIT}")
    endif()
    set(LLAMA_CPP_DIR "${FETCHED_LLAMA_DIR}")
endif()

if(NOT EXISTS "${LLAMA_CPP_DIR}/src/models/qwen35.cpp" OR NOT EXISTS "${LLAMA_CPP_DIR}/src/models/qwen35moe.cpp")
    message(FATAL_ERROR "llama.cpp at ${LLAMA_CPP_DIR} does not contain Qwen3.5 (qwen35 / qwen35moe) model implementations. Please update llama.cpp to ${LLAMA_CPP_COMMIT} or later.")
endif()

# Build shared ggml/llama libraries + all Android ARM64 CPU variants (DOTPROD/FP16/I8MM/SVE2)
# so ggml_backend_load_all_from_path() selects the fastest SIMD backend for the device at runtime.
#
# Vulkan GPU acceleration (Mali-G720 / Adreno etc.): ggml builds its own shaderc +
# host shader-generator sub-builds, so a *host* C/C++ compiler must be on PATH
# (CI installs gcc/g++). We probe for it here and only enable Vulkan when the
# toolchain can actually compile — otherwise we fall back to CPU-only silently
# instead of breaking the whole build. Vulkan headers/lib come from the NDK
# sysroot (libvulkan.so + vulkan headers ship with the NDK).
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)

unset(AIAGENT_HOST_C_COMPILER CACHE)
unset(AIAGENT_HOST_CXX_COMPILER CACHE)
unset(AIAGENT_HOST_NINJA CACHE)
find_program(AIAGENT_HOST_C_COMPILER NAMES gcc clang cc NO_CMAKE_FIND_ROOT_PATH)
find_program(AIAGENT_HOST_CXX_COMPILER NAMES g++ clang++ c++ NO_CMAKE_FIND_ROOT_PATH)
if(AIAGENT_HOST_C_COMPILER MATCHES "(/ndk/|/android/sdk/|toolchains/llvm)")
    set(AIAGENT_HOST_C_COMPILER "")
endif()
if(AIAGENT_HOST_CXX_COMPILER MATCHES "(/ndk/|/android/sdk/|toolchains/llvm)")
    set(AIAGENT_HOST_CXX_COMPILER "")
endif()

find_program(AIAGENT_HOST_NINJA NAMES ninja NO_CMAKE_FIND_ROOT_PATH)
if(NOT AIAGENT_HOST_NINJA AND CMAKE_MAKE_PROGRAM AND EXISTS "${CMAKE_MAKE_PROGRAM}")
    set(AIAGENT_HOST_NINJA "${CMAKE_MAKE_PROGRAM}")
endif()

set(AIAGENT_HOST_TOOLCHAIN_WORKS FALSE)
if(CMAKE_CROSSCOMPILING AND AIAGENT_HOST_C_COMPILER AND AIAGENT_HOST_CXX_COMPILER AND AIAGENT_HOST_NINJA)
    set(_probe_dir "${CMAKE_CURRENT_BINARY_DIR}/host_probe")
    file(MAKE_DIRECTORY "${_probe_dir}")
    file(WRITE "${_probe_dir}/probe.cpp" "#include <iostream>\nint main() { return 0; }\n")
    execute_process(
        COMMAND "${AIAGENT_HOST_CXX_COMPILER}" "${_probe_dir}/probe.cpp" -o "${_probe_dir}/probe_bin"
        RESULT_VARIABLE _host_probe_res
        OUTPUT_QUIET
        ERROR_QUIET
    )
    if(_host_probe_res EQUAL 0)
        set(AIAGENT_HOST_TOOLCHAIN_WORKS TRUE)
    endif()
endif()

# NOTE: AGP passes the NDK toolchain file but does NOT set CMAKE_ANDROID,
# so gating on it silently disables Vulkan. CMAKE_CROSSCOMPILING is the
# reliable signal here (ggml's own vulkan-shaders-gen host sub-build keys
# off it too). The Vulkan headers/lib come from the NDK sysroot + Vulkan-Hpp.
if(AIAGENT_HOST_TOOLCHAIN_WORKS)
    message(STATUS "Enabling GGML_VULKAN (host compilers: ${AIAGENT_HOST_C_COMPILER}, ${AIAGENT_HOST_CXX_COMPILER}, ninja: ${AIAGENT_HOST_NINJA})")
    if(AIAGENT_HOST_NINJA)
        set(VULKAN_SHADER_GEN_CMAKE_ARGS "-DCMAKE_MAKE_PROGRAM=${AIAGENT_HOST_NINJA}")
    endif()
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
else()
    message(WARNING "Vulkan disabled: crosscompiling=${CMAKE_CROSSCOMPILING} hostC=${AIAGENT_HOST_C_COMPILER} hostCXX=${AIAGENT_HOST_CXX_COMPILER} ninja=${AIAGENT_HOST_NINJA} hostProbe=${AIAGENT_HOST_TOOLCHAIN_WORKS} — falling back to CPU SIMD only")
    set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
endif()

# ggml-vulkan includes <vulkan/vulkan.hpp> (the C++ Vulkan-Hpp headers), which
# the NDK sysroot does NOT ship (it only has the C vulkan.h). Fetch matching
# Vulkan-Headers (C) + Vulkan-Hpp (C++) at the same SDK version and put them
# FIRST on ggml-vulkan's include path below, so the C/C++ pair always agrees
# on VK_HEADER_VERSION (vulkan.hpp static-asserts it). libvulkan itself still
# comes from the NDK sysroot stub at link time.
set(AIAGENT_VK_HEADERS_DIR "${CMAKE_BINARY_DIR}/vk_headers/Vulkan-Headers")
set(AIAGENT_VK_HPP_DIR "${CMAKE_BINARY_DIR}/vk_headers/Vulkan-Hpp")
set(AIAGENT_VK_HEADERS_OK FALSE)
if(GGML_VULKAN)
    find_package(Git QUIET)
    if(GIT_FOUND)
        if(NOT EXISTS "${AIAGENT_VK_HEADERS_DIR}/include/vulkan/vulkan_core.h")
            message(STATUS "Fetching Vulkan-Headers (vulkan-sdk-1.4.370.0) into ${AIAGENT_VK_HEADERS_DIR}...")
            execute_process(
                COMMAND "${GIT_EXECUTABLE}" clone --depth 1 --branch vulkan-sdk-1.4.370.0
                        https://github.com/KhronosGroup/Vulkan-Headers.git "${AIAGENT_VK_HEADERS_DIR}"
                RESULT_VARIABLE AIAGENT_VK_HEADERS_CLONE_RES)
        else()
            set(AIAGENT_VK_HEADERS_CLONE_RES 0)
        endif()
        if(NOT EXISTS "${AIAGENT_VK_HPP_DIR}/vulkan/vulkan.hpp")
            message(STATUS "Fetching Vulkan-Hpp (v1.4.370) into ${AIAGENT_VK_HPP_DIR}...")
            execute_process(
                COMMAND "${GIT_EXECUTABLE}" clone --depth 1 --branch v1.4.370
                        https://github.com/KhronosGroup/Vulkan-Hpp.git "${AIAGENT_VK_HPP_DIR}"
                RESULT_VARIABLE AIAGENT_VK_HPP_CLONE_RES)
        else()
            set(AIAGENT_VK_HPP_CLONE_RES 0)
        endif()
        if(AIAGENT_VK_HEADERS_CLONE_RES EQUAL 0 AND AIAGENT_VK_HPP_CLONE_RES EQUAL 0
           AND EXISTS "${AIAGENT_VK_HEADERS_DIR}/include/vulkan/vulkan_core.h"
           AND EXISTS "${AIAGENT_VK_HPP_DIR}/vulkan/vulkan.hpp")
            set(AIAGENT_VK_HEADERS_OK TRUE)
        else()
            message(WARNING "Failed to fetch Vulkan headers (Headers res=${AIAGENT_VK_HEADERS_CLONE_RES}, Hpp res=${AIAGENT_VK_HPP_CLONE_RES}) — falling back to CPU SIMD only")
            set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
        endif()
    else()
        message(WARNING "Git not found, cannot fetch Vulkan headers — falling back to CPU SIMD only")
        set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
    endif()
endif()

set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_TOOLS_INSTALL OFF CACHE BOOL "" FORCE)

add_subdirectory("${LLAMA_CPP_DIR}" llama_build)

# Put the fetched C headers + C++ Vulkan-Hpp FIRST on ggml-vulkan's include
# path (before the NDK sysroot) so <vulkan/vulkan.hpp> resolves and the
# C/C++ pair agrees on VK_HEADER_VERSION. PRIVATE only: the public ggml
# headers do not expose Vulkan types, so nothing leaks to our JNI target.
if(AIAGENT_VK_HEADERS_OK AND TARGET ggml-vulkan)
    target_include_directories(ggml-vulkan BEFORE PRIVATE
        "${AIAGENT_VK_HEADERS_DIR}/include"
        "${AIAGENT_VK_HPP_DIR}")
    message(STATUS "ggml-vulkan include dirs prepended: ${AIAGENT_VK_HEADERS_DIR}/include, ${AIAGENT_VK_HPP_DIR}")
endif()

add_library(llama_android SHARED
    llama_android_jni.cpp
)

target_include_directories(llama_android
    PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/src"
    "${LLAMA_CPP_DIR}/ggml/include"
)

target_compile_definitions(llama_android PRIVATE
    LLAMA_ANDROID_REV="${LLAMA_CPP_SHORT_REV}"
)

target_compile_options(llama_android PRIVATE -O3 -fexceptions)

target_link_libraries(llama_android
    PRIVATE
    llama
    ggml
    log
    android
)
