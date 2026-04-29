cmake_minimum_required(VERSION 3.22.1)
project("pipertts")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Include directories
include_directories(
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

# Copy prebuilt libraries to build directory to avoid absolute path issues
set(PIPER_LIB_PATH ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libpiper.so)
set(ONNX_LIB_PATH ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libonnxruntime.so)

# Copy to build directory
configure_file(${PIPER_LIB_PATH} ${CMAKE_CURRENT_BINARY_DIR}/libpiper.so COPYONLY)
configure_file(${ONNX_LIB_PATH} ${CMAKE_CURRENT_BINARY_DIR}/libonnxruntime.so COPYONLY)

# Add the shared libraries from build directory
add_library(piper SHARED IMPORTED)
set_target_properties(piper PROPERTIES
    IMPORTED_LOCATION ${CMAKE_CURRENT_BINARY_DIR}/libpiper.so
    IMPORTED_NO_SONAME TRUE
)

add_library(onnxruntime SHARED IMPORTED)
set_target_properties(onnxruntime PROPERTIES
    IMPORTED_LOCATION ${CMAKE_CURRENT_BINARY_DIR}/libonnxruntime.so
    IMPORTED_NO_SONAME TRUE
)

# Build the JNI library
add_library(piperttsjni SHARED
    piper_jni.cpp
)

target_link_libraries(piperttsjni
    piper
    onnxruntime
    log
)
