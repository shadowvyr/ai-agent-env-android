cmake_minimum_required(VERSION 3.22.1)
project("llama_android")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LOCAL_LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")
set(FETCHED_LLAMA_DIR "${CMAKE_CURRENT_BINARY_DIR}/llama_src")

if(EXISTS "${LOCAL_LLAMA_DIR}/CMakeLists.txt")
    set(LLAMA_CPP_DIR "${LOCAL_LLAMA_DIR}")
else()
    if(NOT EXISTS "${FETCHED_LLAMA_DIR}/CMakeLists.txt")
        find_package(Git REQUIRED)
        message(STATUS "Fetching upstream llama.cpp into ${FETCHED_LLAMA_DIR}...")
        file(REMOVE_RECURSE "${FETCHED_LLAMA_DIR}")
        execute_process(
            COMMAND "${GIT_EXECUTABLE}" clone --depth 1 https://github.com/ggml-org/llama.cpp.git "${FETCHED_LLAMA_DIR}"
            RESULT_VARIABLE LLAMA_CLONE_RES
        )
        if(NOT LLAMA_CLONE_RES EQUAL 0 OR NOT EXISTS "${FETCHED_LLAMA_DIR}/CMakeLists.txt")
            message(FATAL_ERROR "Failed to fetch llama.cpp source into ${FETCHED_LLAMA_DIR}. Check network access or place llama.cpp at ${LOCAL_LLAMA_DIR}.")
        endif()
    endif()
    set(LLAMA_CPP_DIR "${FETCHED_LLAMA_DIR}")
endif()

# Build static ggml/llama libraries into a single self-contained libllama_android.so
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)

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

add_library(llama_android SHARED
    llama_android_jni.cpp
)

target_include_directories(llama_android
    PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
)

target_compile_options(llama_android PRIVATE -O3 -fexceptions)

target_link_libraries(llama_android
    PRIVATE
    llama
    ggml
    log
    android
)
