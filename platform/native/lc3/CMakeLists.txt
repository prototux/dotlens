cmake_minimum_required(VERSION 3.22.1)
project(nelc3 C)

# google/liblc3 (Apache-2.0), vendored unmodified in ./liblc3 (upstream commit 8e1e722c, via evenapp v1).
# Built by :platform:android (externalNativeBuild); :platform:desktop builds the same sources with build_host.sh.
file(GLOB LC3_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/liblc3/src/*.c)
add_library(nelc3 SHARED lc3_jni.c ${LC3_SOURCES})
target_include_directories(nelc3 PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/liblc3/include ${CMAKE_CURRENT_SOURCE_DIR}/liblc3/src)
target_compile_options(nelc3 PRIVATE -O2 -std=c11 -ffast-math -Wno-unused-parameter)
target_link_libraries(nelc3 m)
# Android 15+ devices may use 16 KB pages; NDK r28 aligns by default, kept explicit for older toolchains.
target_link_options(nelc3 PRIVATE "-Wl,-z,max-page-size=16384")
