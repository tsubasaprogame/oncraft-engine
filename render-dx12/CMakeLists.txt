# OnCraft DX12 Render Project
cmake_minimum_required(VERSION 3.15)

project(oncraft-render-dx12 LANGUAGES CXX)

# C++17
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Windows GUI app (no console window)
set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} /SUBSYSTEM:WINDOWS /ENTRY:wWinMainCRTStartup")

# Include directories
include_directories(
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party
    ${CMAKE_CURRENT_SOURCE_DIR}/src
)

# Source files
add_executable(oncraft-render-dx12
    src/main.cpp
    src/net/BridgeClient.cpp
)

# Link libraries
target_link_libraries(oncraft-render-dx12 PRIVATE
    d3d12
    dxgi
    dxguid
    d3dcompiler
    user32
    gdi32
    ws2_32
)

# Debug by default
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Debug)
endif()
