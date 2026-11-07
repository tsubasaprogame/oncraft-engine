#include "audio/AudioEngine.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <map>
#include <set>
#include <stdexcept>
#include <tuple>
#include <utility>

#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <xaudio2.h>
#include <wrl.h>

#pragma comment(lib, "xaudio2.lib")

namespace {

std::uint16_t read16(const std::vector<std::uint8_t>& bytes, std::size_t offset) {
    if (offset + 2 > bytes.size()) throw std::runtime_error("WAV: truncated 16-bit field");
    return static_cast<std::uint16_t>(bytes[offset] | (bytes[offset + 1] << 8));
}

std::uint32_t read32(const std::vector<std::uint8_t>& bytes, std::size_t offset) {
    if (offset + 4 > bytes.size()) throw std::runtime_error("WAV: truncated 32-bit field");
    return static_cast<std::uint32_t>(bytes[offset]) |
        (static_cast<std::uint32_t>(bytes[offset + 1]) << 8) |
        (static_cast<std::uint32_t>(bytes[offset + 2]) << 16) |
        (static_cast<std::uint32_t>(bytes[offset + 3]) << 24);
}

bool fourcc(const std::vector<std::uint8_t>& bytes, std::size_t offset, const char* expected) {
    return offset + 4 <= bytes.size() && std::memcmp(bytes.data() + offset, expected, 4) == 0;
}

std::vector<std::uint8_t> readFile(const std::filesystem::path& path) {
    std::ifstream input(path, std::ios::binary | std::ios::ate);
    if (!input) throw std::runtime_error("WAV: cannot open " + path.string());
    const auto size = input.tellg();
    if (size <= 0) throw std::runtime_error("WAV: empty " + path.string());
    std::vector<std::uint8_t> bytes(static_cast<std::size_t>(size));
    input.seekg(0);
    input.read(reinterpret_cast<char*>(bytes.data()), size);
    if (!input) throw std::runtime_error("WAV: cannot read " + path.string());
    return bytes;
}

std::string soundPath(AudioCue cue) {
    switch (cue) {
    case AudioCue::Engine: return "engine.wav";
    case AudioCue::Laser: return "laser.wav";
    case AudioCue::Hit: return "hit.wav";
    case AudioCue::Explosion: return "explosion.wav";
    case AudioCue::ModuleBreak: return "module_break.wav";
    }
    throw std::runtime_error("Unknown audio cue");
}

class DeviceSink final : public AudioSink {
public:
    DeviceSink(const std::string& directory, const std::map<AudioCue, WavData>& sounds)
        : sounds_(sounds) {
        (void)directory;
        if (FAILED(XAudio2Create(&engine_, 0, XAUDIO2_DEFAULT_PROCESSOR))) {
            throw std::runtime_error("XAudio2 device unavailable");
        }
        if (FAILED(engine_->CreateMasteringVoice(&mastering_))) {
            throw std::runtime_error("XAudio2 mastering voice unavailable");
        }
        XAUDIO2_VOICE_DETAILS details = {};
        mastering_->GetVoiceDetails(&details);
        destinationChannels_ = details.InputChannels;
        listenerForward_ = {0, 0, -1};
        listenerUp_ = {0, 1, 0};
    }

    ~DeviceSink() override {
        for (auto& [key, voice] : loops_) destroy(voice);
        for (auto& voice : oneShots_) destroy(voice);
        if (mastering_) mastering_->DestroyVoice();
        if (engine_) engine_->Release();
    }

    void play(AudioCue cue, const std::string& key, const AudioPosition& position, bool loop) override {
        const auto sound = sounds_.find(cue);
        if (sound == sounds_.end()) return;
        if (loop && loops_.find(key) != loops_.end()) return;
        cleanupOneShots();
        Voice voice;
        voice.position = position;
        voice.channels = sound->second.channels;
        WAVEFORMATEX format = {};
        format.wFormatTag = WAVE_FORMAT_PCM;
        format.nChannels = sound->second.channels;
        format.nSamplesPerSec = sound->second.sampleRate;
        format.wBitsPerSample = sound->second.bitsPerSample;
        format.nBlockAlign = static_cast<WORD>(format.nChannels * format.wBitsPerSample / 8);
        format.nAvgBytesPerSec = format.nSamplesPerSec * format.nBlockAlign;
        if (FAILED(engine_->CreateSourceVoice(&voice.voice, &format, 0, XAUDIO2_DEFAULT_FREQ_RATIO, nullptr))) return;
        XAUDIO2_BUFFER buffer = {};
        buffer.AudioBytes = static_cast<UINT32>(sound->second.pcm.size());
        buffer.pAudioData = sound->second.pcm.data();
        buffer.Flags = XAUDIO2_END_OF_STREAM;
        buffer.LoopCount = loop ? XAUDIO2_LOOP_INFINITE : 0;
        if (FAILED(voice.voice->SubmitSourceBuffer(&buffer)) || FAILED(voice.voice->Start())) {
            destroy(voice);
            return;
        }
        spatialize(voice);
        if (loop) loops_[key] = voice;
        else {
            oneShots_.push_back(voice);
            ++oneShotsPlayed_;
        }
    }

    void move(const std::string& key, const AudioPosition& position) override {
        const auto found = loops_.find(key);
        if (found == loops_.end()) return;
        found->second.position = position;
        spatialize(found->second);
    }

    void stop(const std::string& key) override {
        const auto found = loops_.find(key);
        if (found == loops_.end()) return;
        destroy(found->second);
        loops_.erase(found);
    }

    void listener(
        const AudioPosition& position, const AudioPosition& forward, const AudioPosition& up) override {
        listenerPosition_ = position;
        listenerForward_ = forward;
        listenerUp_ = up;
        for (auto& [key, voice] : loops_) spatialize(voice);
    }

    std::size_t activeLoops() const { return loops_.size(); }
    std::uint64_t oneShotsPlayed() const { return oneShotsPlayed_; }

private:
    struct Voice {
        IXAudio2SourceVoice* voice = nullptr;
        AudioPosition position;
        UINT32 channels = 1;
    };

    IXAudio2* engine_ = nullptr;
    IXAudio2MasteringVoice* mastering_ = nullptr;
    const std::map<AudioCue, WavData> sounds_;
    std::map<std::string, Voice> loops_;
    std::vector<Voice> oneShots_;
    AudioPosition listenerPosition_;
    AudioPosition listenerForward_;
    AudioPosition listenerUp_;
    UINT32 destinationChannels_ = 2;
    std::uint64_t oneShotsPlayed_ = 0;

    static void destroy(Voice& voice) {
        if (!voice.voice) return;
        voice.voice->Stop();
        voice.voice->DestroyVoice();
        voice.voice = nullptr;
    }

    void cleanupOneShots() {
        auto current = oneShots_.begin();
        while (current != oneShots_.end()) {
            XAUDIO2_VOICE_STATE state = {};
            current->voice->GetState(&state);
            if (state.BuffersQueued == 0) {
                destroy(*current);
                current = oneShots_.erase(current);
            } else {
                ++current;
            }
        }
        while (oneShots_.size() >= 24) {
            destroy(oneShots_.front());
            oneShots_.erase(oneShots_.begin());
        }
    }

    void spatialize(Voice& voice) {
        if (!voice.voice || !mastering_) return;
        const float dx = voice.position.x - listenerPosition_.x;
        const float dy = voice.position.y - listenerPosition_.y;
        const float dz = voice.position.z - listenerPosition_.z;
        const float distance = std::sqrt(dx * dx + dy * dy + dz * dz);
        const float volume = 1.0f / (1.0f + distance / 35.0f);
        voice.voice->SetVolume(volume);
        const float rightX = -listenerForward_.z;
        const float rightZ = listenerForward_.x;
        const float pan = distance > 0.001f
            ? std::clamp((dx * rightX + dz * rightZ) / distance, -1.0f, 1.0f) : 0.0f;
        std::vector<float> matrix(static_cast<std::size_t>(voice.channels) * destinationChannels_, 0.0f);
        if (voice.channels == 1) {
            matrix[0] = std::sqrt(std::max(0.0f, (1.0f - pan) * 0.5f));
            if (destinationChannels_ > 1) matrix[1] = std::sqrt(std::max(0.0f, (1.0f + pan) * 0.5f));
        } else {
            for (UINT32 channel = 0; channel < std::min(voice.channels, destinationChannels_); ++channel) {
                matrix[static_cast<std::size_t>(channel) * destinationChannels_ + channel] = 1.0f;
            }
        }
        voice.voice->SetOutputMatrix(mastering_, voice.channels, destinationChannels_, matrix.data());
    }
};

} // namespace

WavData decodeWav(const std::vector<std::uint8_t>& bytes) {
    if (!fourcc(bytes, 0, "RIFF") || !fourcc(bytes, 8, "WAVE")) {
        throw std::runtime_error("WAV: missing RIFF/WAVE header");
    }
    bool haveFormat = false;
    WavData result;
    std::size_t offset = 12;
    while (offset + 8 <= bytes.size()) {
        const std::uint32_t size = read32(bytes, offset + 4);
        const std::size_t data = offset + 8;
        if (data + size > bytes.size()) throw std::runtime_error("WAV: truncated chunk");
        if (fourcc(bytes, offset, "fmt ")) {
            if (size < 16) throw std::runtime_error("WAV: short format chunk");
            const std::uint16_t format = read16(bytes, data);
            result.channels = read16(bytes, data + 2);
            result.sampleRate = read32(bytes, data + 4);
            result.bitsPerSample = read16(bytes, data + 14);
            if (format != 1 || (result.channels != 1 && result.channels != 2) ||
                result.bitsPerSample != 16 || result.sampleRate == 0) {
                throw std::runtime_error("WAV: only PCM16 mono/stereo is supported");
            }
            haveFormat = true;
        } else if (fourcc(bytes, offset, "data")) {
            if (!haveFormat) throw std::runtime_error("WAV: data precedes format");
            result.pcm.assign(bytes.begin() + static_cast<std::ptrdiff_t>(data),
                              bytes.begin() + static_cast<std::ptrdiff_t>(data + size));
            return result;
        }
        offset = data + size + (size & 1U);
    }
    throw std::runtime_error("WAV: missing fmt/data chunk");
}

AudioPosition audioPosition(const Point& point) {
    return {static_cast<float>(point.x / 10.0), 0.0f, static_cast<float>(-point.y / 10.0)};
}

struct AudioScene::Impl {
    using ModuleKey = std::tuple<std::string, int, std::string>;
    using ShotKey = std::tuple<std::string, int, int>;
    struct ShotState {
        Shot shot;
        int elapsedAtReceipt = 0;
        std::int64_t receivedAt = 0;
        bool explosion = false;
        bool fired = false;
        bool impacted = false;
    };

    AudioSink& sink;
    std::int64_t tickNanos;
    std::map<std::string, AudioPosition> activeEngines;
    std::optional<Snapshot> current;
    std::map<ModuleKey, bool> previousModules;
    std::map<ShotKey, ShotState> shots;
    std::set<std::string> explodedTargets;

    Impl(AudioSink& output, std::int64_t tickDuration) : sink(output), tickNanos(tickDuration) {}

    void updateEngines(const Snapshot& snapshot) {
        const Ship* player = nullptr;
        for (const auto& candidate : snapshot.ships) if (candidate.player) { player = &candidate; break; }
        std::vector<std::pair<std::string, const Ship*>> selected;
        if (snapshot.location.kind == "SPACE" && player) {
            if (player->speed > 0) selected.push_back({"ship:" + snapshot.systemId + ":" + player->id, player});
            std::vector<const Ship*> npcs;
            for (const auto& candidate : snapshot.ships) {
                if (!candidate.player && candidate.speed > 0) npcs.push_back(&candidate);
            }
            std::sort(npcs.begin(), npcs.end(), [&](const Ship* left, const Ship* right) {
                const auto distance = [&](const Ship* ship) {
                    const double dx = ship->position.x - player->position.x;
                    const double dy = ship->position.y - player->position.y;
                    return dx * dx + dy * dy;
                };
                return std::make_tuple(distance(left), left->id) < std::make_tuple(distance(right), right->id);
            });
            if (npcs.size() > 7) npcs.resize(7);
            for (const auto* npc : npcs) selected.push_back({"ship:" + snapshot.systemId + ":" + npc->id, npc});
        }
        std::set<std::string> keys;
        for (const auto& [key, ship] : selected) keys.insert(key);
        auto active = activeEngines.begin();
        while (active != activeEngines.end()) {
            if (keys.find(active->first) == keys.end()) {
                sink.stop(active->first);
                active = activeEngines.erase(active);
            } else {
                ++active;
            }
        }
        for (const auto& [key, ship] : selected) {
            const auto position = audioPosition(ship->position);
            if (activeEngines.find(key) == activeEngines.end()) sink.play(AudioCue::Engine, key, position, true);
            else sink.move(key, position);
            activeEngines[key] = position;
        }
        if (snapshot.location.kind == "SPACE" && player) {
            const double heading = player->heading;
            sink.listener(audioPosition(player->position),
                {static_cast<float>(std::cos(heading)), 0.0f, static_cast<float>(-std::sin(heading))},
                {0.0f, 1.0f, 0.0f});
        }
    }

    void update(const Snapshot& snapshot, std::int64_t nowNanos) {
        updateEngines(snapshot);
        const auto old = current;
        if (old && old->systemId == snapshot.systemId && snapshot.sequence <= old->sequence) return;
        if (snapshot.location.kind != "SPACE") {
            current.reset();
            previousModules.clear();
            shots.clear();
            explodedTargets.clear();
            return;
        }
        if (!old || old->systemId != snapshot.systemId) {
            previousModules.clear();
            shots.clear();
            explodedTargets.clear();
        }

        std::map<ModuleKey, bool> nextModules;
        for (const auto& ship : snapshot.ships) {
            for (const auto& module : ship.modules) {
                const ModuleKey key{ship.id, module.slotIndex, module.moduleId};
                const auto previous = previousModules.find(key);
                if (module.broken && previous != previousModules.end() && !previous->second) {
                    sink.play(AudioCue::ModuleBreak, "", audioPosition(ship.position), false);
                }
                nextModules[key] = module.broken;
            }
        }
        previousModules = std::move(nextModules);

        std::map<std::string, double> previousHull;
        if (old && old->systemId == snapshot.systemId) {
            for (const auto& ship : old->ships) previousHull[ship.id] = ship.hullHp;
        }
        std::set<std::string> destroyed;
        for (const auto& ship : snapshot.ships) {
            const auto previous = previousHull.find(ship.id);
            if (previous != previousHull.end() && previous->second > 0 && ship.hullHp <= 0) {
                destroyed.insert(ship.id);
            }
        }
        const int elapsed = snapshot.combat
            ? std::max(0, snapshot.combat->resolutionTicksTotal - snapshot.combat->tickRemaining) : 0;
        std::map<ShotKey, ShotState> nextShots;
        if (snapshot.combat) {
            for (const auto& shot : snapshot.combat->lastShots) {
                const ShotKey key{snapshot.systemId, snapshot.combat->turnNumber, shot.volleyIndex};
                const auto previous = shots.find(key);
                const bool isNew = previous == shots.end();
                bool explosion = previous != shots.end() && previous->second.explosion;
                if (isNew && destroyed.find(shot.targetId) != destroyed.end() &&
                    explodedTargets.find(shot.targetId) == explodedTargets.end()) {
                    explosion = true;
                    explodedTargets.insert(shot.targetId);
                }
                ShotState state;
                state.shot = shot;
                state.elapsedAtReceipt = elapsed;
                state.receivedAt = nowNanos;
                state.explosion = explosion;
                if (previous != shots.end()) {
                    state.receivedAt = previous->second.elapsedAtReceipt == elapsed
                        ? previous->second.receivedAt : nowNanos;
                    state.fired = previous->second.fired;
                    state.impacted = previous->second.impacted;
                }
                nextShots.emplace(key, state);
            }
        }
        shots = std::move(nextShots);
        current = snapshot;
    }

    void sample(std::int64_t nowNanos) {
        std::vector<ShotKey> ordered;
        for (const auto& [key, state] : shots) ordered.push_back(key);
        std::sort(ordered.begin(), ordered.end(), [&](const ShotKey& left, const ShotKey& right) {
            return std::tie(shots[left].shot.delayTicks, left) < std::tie(shots[right].shot.delayTicks, right);
        });
        for (const auto& key : ordered) {
            auto& state = shots[key];
            const double fraction = std::max(0.0, static_cast<double>(nowNanos - state.receivedAt) / tickNanos);
            const double age = state.elapsedAtReceipt - state.shot.delayTicks + fraction;
            if (!state.fired && age >= 0) {
                sink.play(AudioCue::Laser, "", audioPosition(state.shot.from), false);
                state.fired = true;
            }
            if (!state.impacted && age >= 8) {
                if (state.shot.damage > 0) sink.play(AudioCue::Hit, "", audioPosition(state.shot.to), false);
                if (state.explosion) sink.play(AudioCue::Explosion, "", audioPosition(state.shot.to), false);
                state.impacted = true;
            }
        }
    }
};

AudioScene::AudioScene(AudioSink& sink, std::int64_t tickNanos)
    : impl_(std::make_unique<Impl>(sink, tickNanos)) {}
AudioScene::~AudioScene() = default;
AudioScene::AudioScene(AudioScene&&) noexcept = default;
AudioScene& AudioScene::operator=(AudioScene&&) noexcept = default;
void AudioScene::update(const Snapshot& snapshot, std::int64_t nowNanos) { impl_->update(snapshot, nowNanos); }
void AudioScene::sampleCombat(std::int64_t nowNanos) { impl_->sample(nowNanos); }

struct AudioEngine::Impl {
    std::unique_ptr<DeviceSink> device;
    std::unique_ptr<AudioScene> scene;
    bool isReady = false;
    std::string warningMessage;
};

AudioEngine::AudioEngine() : impl_(std::make_unique<Impl>()) {}
AudioEngine::~AudioEngine() { shutdown(); }

bool AudioEngine::initialize(const std::string& assetDirectory, bool enabled) {
    shutdown();
    impl_ = std::make_unique<Impl>();
    if (!enabled) {
        impl_->warningMessage = "disabled by --no-audio";
        return false;
    }
    try {
        std::map<AudioCue, WavData> sounds;
        for (const auto cue : {AudioCue::Engine, AudioCue::Laser, AudioCue::Hit,
                               AudioCue::Explosion, AudioCue::ModuleBreak}) {
            sounds.emplace(cue, decodeWav(readFile(std::filesystem::path(assetDirectory) / soundPath(cue))));
        }
        impl_->device = std::make_unique<DeviceSink>(assetDirectory, sounds);
        impl_->scene = std::make_unique<AudioScene>(*impl_->device);
        impl_->isReady = true;
        return true;
    } catch (const std::exception& error) {
        impl_->warningMessage = error.what();
        impl_->device.reset();
        impl_->scene.reset();
        return false;
    }
}

void AudioEngine::update(const Snapshot& snapshot, std::int64_t nowNanos) {
    if (impl_->isReady && impl_->scene) impl_->scene->update(snapshot, nowNanos);
}
void AudioEngine::sampleCombat(std::int64_t nowNanos) {
    if (impl_->isReady && impl_->scene) impl_->scene->sampleCombat(nowNanos);
}
void AudioEngine::shutdown() {
    if (!impl_) return;
    impl_->scene.reset();
    impl_->device.reset();
    impl_->isReady = false;
}
bool AudioEngine::ready() const { return impl_->isReady; }
std::size_t AudioEngine::activeLoops() const { return impl_->device ? impl_->device->activeLoops() : 0; }
std::uint64_t AudioEngine::oneShotsPlayed() const { return impl_->device ? impl_->device->oneShotsPlayed() : 0; }
const std::string& AudioEngine::warning() const { return impl_->warningMessage; }
