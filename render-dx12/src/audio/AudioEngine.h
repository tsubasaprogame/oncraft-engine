#pragma once

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include "scene/Snapshot.h"

struct AudioPosition {
    float x = 0;
    float y = 0;
    float z = 0;
};

enum class AudioCue {
    Engine,
    Laser,
    Hit,
    Explosion,
    ModuleBreak,
};

struct WavData {
    std::uint16_t channels = 0;
    std::uint32_t sampleRate = 0;
    std::uint16_t bitsPerSample = 0;
    std::vector<std::uint8_t> pcm;
};

WavData decodeWav(const std::vector<std::uint8_t>& bytes);
AudioPosition audioPosition(const Point& point);

class AudioSink {
public:
    virtual ~AudioSink() = default;
    virtual void play(AudioCue cue, const std::string& key, const AudioPosition& position, bool loop) = 0;
    virtual void move(const std::string& key, const AudioPosition& position) = 0;
    virtual void stop(const std::string& key) = 0;
    virtual void listener(
        const AudioPosition& position, const AudioPosition& forward, const AudioPosition& up) = 0;
};

class AudioScene {
public:
    explicit AudioScene(AudioSink& sink, std::int64_t tickNanos = 33'333'333);
    ~AudioScene();
    AudioScene(AudioScene&&) noexcept;
    AudioScene& operator=(AudioScene&&) noexcept;
    AudioScene(const AudioScene&) = delete;
    AudioScene& operator=(const AudioScene&) = delete;

    void update(const Snapshot& snapshot, std::int64_t nowNanos = 0);
    void sampleCombat(std::int64_t nowNanos);

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

class AudioEngine {
public:
    AudioEngine();
    ~AudioEngine();
    AudioEngine(const AudioEngine&) = delete;
    AudioEngine& operator=(const AudioEngine&) = delete;

    bool initialize(const std::string& assetDirectory, bool enabled = true);
    void update(const Snapshot& snapshot, std::int64_t nowNanos = 0);
    void sampleCombat(std::int64_t nowNanos);
    void shutdown();

    bool ready() const;
    std::size_t activeLoops() const;
    std::uint64_t oneShotsPlayed() const;
    const std::string& warning() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
