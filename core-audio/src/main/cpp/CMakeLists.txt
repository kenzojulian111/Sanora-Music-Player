cmake_minimum_required(VERSION 3.22.1)
project(sonora_native LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_CXXLIBS OFF CACHE BOOL "" FORCE)
set(BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(BUILD_DOCS OFF CACHE BOOL "" FORCE)
set(INSTALL_MANPAGES OFF CACHE BOOL "" FORCE)
set(WITH_OGG OFF CACHE BOOL "" FORCE)
add_subdirectory(vendor/oboe-1.11.2 EXCLUDE_FROM_ALL)
if(ANDROID AND CMAKE_SIZEOF_VOID_P EQUAL 4 AND ANDROID_PLATFORM_LEVEL GREATER_EQUAL 24)
    # Bionic redirects fseeko/ftello to their large-file variants on 32-bit Android.
    add_compile_definitions(_FILE_OFFSET_BITS=64 HAVE_FSEEKO=1)
endif()
add_subdirectory(vendor/flac-1.5.0 EXCLUDE_FROM_ALL)
add_library(sonora_native SHARED engine.cpp usb_probe.cpp)
target_link_libraries(sonora_native PRIVATE oboe FLAC android log)

add_executable(sonora_native_tests native_tests.cpp)

add_executable(sonora_core_tests core_runtime_tests.cpp)
target_link_libraries(sonora_core_tests PRIVATE FLAC)

# U4 and Direct USB share packet sizing. U10 uses explicit feedback when negotiated.
set(UAC_MATH_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../third_party/MagosVox-libuac/native/src")
target_sources(sonora_core_tests PRIVATE "${UAC_MATH_DIR}/packet_sizer.cpp")
target_include_directories(sonora_core_tests PRIVATE "${UAC_MATH_DIR}")
target_sources(sonora_native PRIVATE usb_tone.cpp "${UAC_MATH_DIR}/packet_sizer.cpp" "${UAC_MATH_DIR}/feedback.cpp")
target_include_directories(sonora_native PRIVATE "${UAC_MATH_DIR}")
add_executable(sonora_uac_tests
    ../../test/cpp/uac_math_tests.cpp
    "${UAC_MATH_DIR}/packet_sizer.cpp"
    "${UAC_MATH_DIR}/feedback.cpp")
target_include_directories(sonora_uac_tests PRIVATE "${UAC_MATH_DIR}")
