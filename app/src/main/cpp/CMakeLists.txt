cmake_minimum_required(VERSION 3.22.1)
project(argos_ctranslate2_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
add_compile_options(-fPIC)

include(FetchContent)

set(SPM_ENABLE_SHARED OFF CACHE BOOL "" FORCE)
set(SPM_BUILD_TEST OFF CACHE BOOL "" FORCE)
set(SPM_ENABLE_TCMALLOC OFF CACHE BOOL "" FORCE)
set(SPM_USE_BUILTIN_PROTOBUF ON CACHE BOOL "" FORCE)

FetchContent_Declare(
  sentencepiece
  GIT_REPOSITORY https://github.com/google/sentencepiece.git
  GIT_TAG v0.2.0
  GIT_SHALLOW TRUE
)

set(WITH_MKL OFF CACHE BOOL "" FORCE)
set(WITH_DNNL OFF CACHE BOOL "" FORCE)
set(WITH_ACCELERATE OFF CACHE BOOL "" FORCE)
set(WITH_OPENBLAS OFF CACHE BOOL "" FORCE)
set(WITH_RUY ON CACHE BOOL "" FORCE)
set(WITH_CUDA OFF CACHE BOOL "" FORCE)
set(WITH_CUDNN OFF CACHE BOOL "" FORCE)
set(WITH_TENSOR_PARALLEL OFF CACHE BOOL "" FORCE)
set(WITH_FLASH_ATTN OFF CACHE BOOL "" FORCE)
set(ENABLE_CPU_DISPATCH OFF CACHE BOOL "" FORCE)
set(OPENMP_RUNTIME "NONE" CACHE STRING "" FORCE)
set(BUILD_CLI OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
  ctranslate2
  GIT_REPOSITORY https://github.com/OpenNMT/CTranslate2.git
  GIT_TAG v4.5.0
  GIT_SHALLOW TRUE
  GIT_SUBMODULES "third_party/spdlog" "third_party/ruy" "third_party/cpu_features" "third_party/cxxopts"
  GIT_SUBMODULES_RECURSE TRUE
  PATCH_COMMAND ${CMAKE_COMMAND} -P ${CMAKE_CURRENT_LIST_DIR}/patch_ct2_android.cmake
)

FetchContent_MakeAvailable(sentencepiece ctranslate2)

set_target_properties(ctranslate2 PROPERTIES POSITION_INDEPENDENT_CODE ON)
set_target_properties(sentencepiece-static PROPERTIES POSITION_INDEPENDENT_CODE ON)

add_library(argos_ctranslate2_jni SHARED
  argos_ct2_jni.cpp
)

target_include_directories(argos_ctranslate2_jni PRIVATE
  ${sentencepiece_SOURCE_DIR}/src
  ${ctranslate2_SOURCE_DIR}/include
)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(argos_ctranslate2_jni PRIVATE
  ctranslate2
  sentencepiece-static
  ${log-lib}
  ${android-lib}
)
