# OnCraft DX12 Render Project
cmake_minimum_required(VERSION 3.15)

project(oncraft-render-dx12 LANGUAGES CXX)

# C++17
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(MSVC)
    add_compile_options(/utf-8)
endif()

# Include directories
include_directories(
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party
    ${CMAKE_CURRENT_SOURCE_DIR}/src
)

# The common benchmark report records the commit it was taken on. A checkout
# without git metadata reports "unknown" and adds a limitation instead of a
# fabricated SHA.
execute_process(
    COMMAND git rev-parse HEAD
    WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}
    OUTPUT_VARIABLE ONCRAFT_GIT_COMMIT
    OUTPUT_STRIP_TRAILING_WHITESPACE
    ERROR_QUIET
)
if(NOT ONCRAFT_GIT_COMMIT)
    set(ONCRAFT_GIT_COMMIT "unknown")
endif()
add_compile_definitions(ONCRAFT_GIT_COMMIT="${ONCRAFT_GIT_COMMIT}")

# Pinned meshoptimizer v1.3 (9e1f07b159d3cb777f1c67ed31fc11fd117986f4), MIT.
file(GLOB MESHOPTIMIZER_SOURCES CONFIGURE_DEPENDS third_party/meshoptimizer/*.cpp)
add_library(oncraft-meshoptimizer STATIC ${MESHOPTIMIZER_SOURCES})

# Windows GUI app (no console window)
add_executable(oncraft-render-dx12 WIN32
    src/main.cpp
    src/audio/AudioEngine.cpp
    src/net/BridgeClient.cpp
    src/net/RenderCommand.cpp
    src/dx/Renderer.cpp
    src/dx/GpuVisibility.cpp
    src/dx/GpuProfiler.cpp
    src/dx/MeshShaderRenderer.cpp
    src/render/MeshletBuilder.cpp
    src/render/RenderPipeline.cpp
    src/render/Visibility.cpp
    src/dx/TextureLoader.cpp
    src/dx/SkyRenderer.cpp
    src/sky/SkyProfile.cpp
    src/sky/SkyProfileStore.cpp
    src/dx/OverlayRenderer.cpp
    src/input/GameInput.cpp
    src/presentation/CombatPresentation.cpp
    src/presentation/InteractionPresentation.cpp
    src/presentation/LocationPresentation.cpp
    src/timeline/CombatTimelines.cpp
    src/scene/MeshFactory.cpp
    src/scene/StressScene.cpp
    src/scene/OrbitCamera.cpp
    src/scene/SnapshotInterpolator.cpp
    src/diagnostics/BenchmarkReport.cpp
)

target_compile_definitions(oncraft-render-dx12 PRIVATE NOMINMAX)

# Link libraries
target_link_libraries(oncraft-render-dx12 PRIVATE
    oncraft-meshoptimizer
    d3d12
    dxgi
    dxguid
    d3dcompiler
    dxcompiler
    d2d1
    dwrite
    windowscodecs
    ole32
    user32
    gdi32
    ws2_32
    rpcrt4
    xaudio2
)

# Keep shader compilation local to the build; no system DLL installation.
file(GLOB ONCRAFT_SDK_X64_DIRS LIST_DIRECTORIES true
    "C:/Program Files (x86)/Windows Kits/10/bin/*/x64")
find_file(ONCRAFT_DXCOMPILER_DLL dxcompiler.dll PATHS ${ONCRAFT_SDK_X64_DIRS} NO_DEFAULT_PATH)
find_file(ONCRAFT_DXIL_DLL dxil.dll PATHS ${ONCRAFT_SDK_X64_DIRS} NO_DEFAULT_PATH)
if(ONCRAFT_DXCOMPILER_DLL AND ONCRAFT_DXIL_DLL)
    add_custom_command(TARGET oncraft-render-dx12 POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            "${ONCRAFT_DXCOMPILER_DLL}" "$<TARGET_FILE_DIR:oncraft-render-dx12>/dxcompiler.dll"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            "${ONCRAFT_DXIL_DLL}" "$<TARGET_FILE_DIR:oncraft-render-dx12>/dxil.dll")
endif()

# Debug by default
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Debug)
endif()

include(CTest)
if(BUILD_TESTING)
    add_executable(oncraft-dx12-render-pipeline-tests
        tests/render_pipeline_tests.cpp
        src/render/RenderPipeline.cpp
    )
    add_test(NAME oncraft-dx12-render-pipeline-tests COMMAND oncraft-dx12-render-pipeline-tests)
    add_executable(oncraft-dx12-visibility-tests
        tests/visibility_tests.cpp
        src/render/Visibility.cpp
        src/scene/OrbitCamera.cpp
    )
    add_test(NAME oncraft-dx12-visibility-tests COMMAND oncraft-dx12-visibility-tests)
    add_executable(oncraft-dx12-lod-tests
        tests/lod_tests.cpp
        src/render/LodSelection.cpp
    )
    add_test(NAME oncraft-dx12-lod-tests COMMAND oncraft-dx12-lod-tests)
    add_executable(oncraft-dx12-stress-scene-tests
        tests/stress_scene_tests.cpp
        src/scene/StressScene.cpp
    )
    add_test(NAME oncraft-dx12-stress-scene-tests COMMAND oncraft-dx12-stress-scene-tests)
    add_executable(oncraft-dx12-scene-tests
        tests/scene_tests.cpp
        src/scene/MeshFactory.cpp
        src/scene/SnapshotInterpolator.cpp
        src/scene/OrbitCamera.cpp
    )
    add_test(NAME oncraft-dx12-scene-tests COMMAND oncraft-dx12-scene-tests)
    add_executable(oncraft-dx12-protocol-tests
        tests/protocol_tests.cpp
        src/net/RenderCommand.cpp
    )
    target_link_libraries(oncraft-dx12-protocol-tests PRIVATE rpcrt4)
    add_test(NAME oncraft-dx12-protocol-tests COMMAND oncraft-dx12-protocol-tests)
    add_executable(oncraft-dx12-bridge-tests
        tests/bridge_tests.cpp
        src/net/BridgeClient.cpp
        src/net/RenderCommand.cpp
    )
    target_link_libraries(oncraft-dx12-bridge-tests PRIVATE ws2_32 rpcrt4)
    add_test(NAME oncraft-dx12-bridge-tests COMMAND oncraft-dx12-bridge-tests)
    add_executable(oncraft-dx12-presentation-tests
        tests/presentation_tests.cpp
        src/net/RenderCommand.cpp
        src/input/GameInput.cpp
        src/presentation/LocationPresentation.cpp
        src/presentation/CombatPresentation.cpp
        src/presentation/InteractionPresentation.cpp
        src/timeline/CombatTimelines.cpp
    )
    target_link_libraries(oncraft-dx12-presentation-tests PRIVATE rpcrt4)
    add_test(NAME oncraft-dx12-presentation-tests COMMAND oncraft-dx12-presentation-tests)
    add_executable(oncraft-dx12-audio-tests
        tests/audio_tests.cpp
        src/audio/AudioEngine.cpp
    )
    target_link_libraries(oncraft-dx12-audio-tests PRIVATE xaudio2 ole32)
    add_test(NAME oncraft-dx12-audio-tests COMMAND oncraft-dx12-audio-tests)
    add_executable(oncraft-dx12-sky-profile-tests
        tests/sky_profile_tests.cpp
        src/sky/SkyProfile.cpp
        src/sky/SkyProfileStore.cpp
    )
    add_test(NAME oncraft-dx12-sky-profile-tests COMMAND oncraft-dx12-sky-profile-tests)
    add_executable(oncraft-dx12-meshlet-tests
        tests/meshlet_tests.cpp
        src/render/MeshletBuilder.cpp
        src/scene/MeshFactory.cpp
    )
    target_link_libraries(oncraft-dx12-meshlet-tests PRIVATE oncraft-meshoptimizer)
    add_test(NAME oncraft-dx12-meshlet-tests COMMAND oncraft-dx12-meshlet-tests)
    add_executable(oncraft-dx12-benchmark-report-tests
        tests/benchmark_report_tests.cpp
        src/diagnostics/BenchmarkReport.cpp
    )
    add_test(NAME oncraft-dx12-benchmark-report-tests COMMAND oncraft-dx12-benchmark-report-tests)
endif()
