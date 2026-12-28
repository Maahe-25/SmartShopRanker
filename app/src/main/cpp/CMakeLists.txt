cmake_minimum_required(VERSION 3.22.1)
project(smartshop_llama)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/CMakeLists.txt")
    add_definitions(-DHAVE_LLAMA_CPP=1)
    set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    add_subdirectory(llama.cpp llama_build EXCLUDE_FROM_ALL)
    add_library(smartshop_llama SHARED llama_jni.cpp)
    target_include_directories(smartshop_llama PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/include
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/ggml/include
    )
    target_link_options(smartshop_llama PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_libraries(smartshop_llama llama android log)
else()
    add_library(smartshop_llama SHARED llama_jni.cpp)
    target_link_options(smartshop_llama PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_libraries(smartshop_llama android log)
endif()
