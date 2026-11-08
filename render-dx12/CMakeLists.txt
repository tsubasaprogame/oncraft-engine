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

# Windows GUI app (no console window)
add_executable(oncraft-render-dx12 WIN32
    src/main.cpp
    src/audio/AudioEngine.cpp
    src/net/BridgeClient.cpp
    src/net/RenderCommand.cpp
    src/dx/Renderer.cpp
    src/dx/GpuVisibility.cpp
    src/dx/GpuProfiler.cpp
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
)

target_compile_definitions(oncraft-render-dx12 PRIVATE NOMINMAX)

# Link libraries
target_link_libraries(oncraft-render-dx12 PRIVATE
    d3d12
    dxgi
    dxguid
    d3dcompiler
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
endif()
