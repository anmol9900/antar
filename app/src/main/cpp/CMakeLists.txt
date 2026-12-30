cmake_minimum_required(VERSION 3.22.1)
project(antar C)

# pipe2 and fallocate are Linux extensions.
add_compile_definitions(_GNU_SOURCE)

add_library(antar SHARED antar_jni.c engines.c draft_head.c punch.c read_speed.c add_on.c graphics.c)
target_compile_options(antar PRIVATE -O2 -Wall -Wextra -Werror)
target_link_options(antar PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(antar log dl vulkan)

# The two engines lie in jniLibs and are opened while the app runs; see engines.c. They are arm64 only. The emulator
# gets a stand-in, so screens and settings can be tried there, unless an engine built for it lies in jniLibs too.
if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    target_sources(antar PRIVATE fake_engine.c)
    target_compile_definitions(antar PRIVATE ANTAR_FAKE_ENGINE=1)
endif()
