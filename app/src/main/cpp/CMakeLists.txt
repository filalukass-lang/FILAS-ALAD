cmake_minimum_required(VERSION 3.22)
project(voxnexus_mt_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(VOXNEXUS_MT_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/voxnexus-mt.cpp"
    CACHE PATH "voxnexus-mt.cpp source tree")
if (NOT EXISTS "${VOXNEXUS_MT_DIR}/tools/voxnexus-mt/voxnexus-mt.h")
    message(FATAL_ERROR "voxnexus-mt.cpp submodule is missing")
endif()

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)

string(APPEND CMAKE_SHARED_LINKER_FLAGS " -Wl,-z,max-page-size=16384")
string(APPEND CMAKE_MODULE_LINKER_FLAGS " -Wl,-z,max-page-size=16384")

add_subdirectory(${VOXNEXUS_MT_DIR} voxnexus-mt.cpp)
add_subdirectory(${VOXNEXUS_MT_DIR}/tools/voxnexus-mt voxnexus-mt)

add_library(voxnexus_mt_jni SHARED voxnexus_mt_jni.cpp)
target_link_libraries(voxnexus_mt_jni PRIVATE voxnexus-mt ggml android log)

# Optional general-purpose decoder for the EuroLLM 1.7B GGUF alternative.
# It reuses the same llama/ggml targets already built for VoxNexus; no second
# copy of GGML is introduced into the APK.
add_library(eurollm_jni SHARED eurollm_jni.cpp)
target_link_libraries(eurollm_jni PRIVATE llama ggml android log)
