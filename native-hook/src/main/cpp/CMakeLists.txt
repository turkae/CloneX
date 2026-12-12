cmake_minimum_required(VERSION 3.22.1)
project(vspace LANGUAGES C CXX)

add_library(vspace SHARED
        path_rules.cpp
        elf_hook.cpp
        io_hooks.cpp
        crash_handler.cpp
        vspace_jni.cpp)

target_include_directories(vspace PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(vspace PRIVATE -Wall -Wextra -Wno-unused-parameter -Werror=return-type -O2 -fstack-protector-strong)
# 16 KB sayfa boyutu uyumlulugu (Android 15+)
target_link_options(vspace PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,--exclude-libs,ALL)
target_link_libraries(vspace log dl)
