cmake_minimum_required(VERSION 3.22)
project(sxgl C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

file(GLOB LIBWEBP_DEC ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libwebp/src/dec/*.c)
file(GLOB LIBWEBP_DSP ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libwebp/src/dsp/*.c)
file(GLOB LIBWEBP_UTILS ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libwebp/src/utils/*.c)
# 编码侧也编：libwebp 的 dsp 与 enc 相互引用（VP8EncBands 等），只挑解码文件会缺符号
file(GLOB LIBWEBP_ENC ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libwebp/src/enc/*.c)
file(GLOB LIBWEBP_SHARPYUV ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libwebp/sharpyuv/*.c)
list(FILTER LIBWEBP_DEC EXCLUDE REGEX ".*_sse.*")
list(FILTER LIBWEBP_DSP EXCLUDE REGEX ".*_sse.*")
list(FILTER LIBWEBP_DSP EXCLUDE REGEX ".*_avx.*")
list(FILTER LIBWEBP_DSP EXCLUDE REGEX ".*_mips.*")
list(FILTER LIBWEBP_SHARPYUV EXCLUDE REGEX ".*_sse.*")

add_library(sxgl SHARED
    sx_gl.cpp
    sx_gltf.cpp
    # meshoptimizer 解码所需（EXT_meshopt_compression）
    third_party/meshoptimizer/vertexcodec.cpp
    third_party/meshoptimizer/indexcodec.cpp
    third_party/meshoptimizer/vertexfilter.cpp
    # webp 解码（车模贴图是 image/webp，stb_image 不支持）
    ${LIBWEBP_DEC}
    ${LIBWEBP_DSP}
    ${LIBWEBP_UTILS}
    ${LIBWEBP_ENC}
    ${LIBWEBP_SHARPYUV}
)

target_include_directories(sxgl PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/cgltf
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/stb
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/meshoptimizer
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libwebp
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libwebp/src
)

# 关掉模拟 TLS：部分 bionic 不导出 __emutls_get_address，会导致 dlopen 失败
target_compile_options(sxgl PRIVATE -fno-emulated-tls)

find_library(log-lib log)
find_library(android-lib android)
target_link_libraries(sxgl
    GLESv2
    EGL
    ${android-lib}
    ${log-lib}
    m
)
