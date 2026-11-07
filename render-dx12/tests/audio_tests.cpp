#include <algorithm>
#include <cstdint>
#include <cstring>
#include <iostream>
#include <stdexcept>
#include <string>
#include <tuple>
#include <vector>

#include "audio/AudioEngine.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void append16(std::vector<std::uint8_t>& bytes, std::uint16_t value) {
    bytes.push_back(static_cast<std::uint8_t>(value));
    bytes.push_back(static_cast<std::uint8_t>(value >> 8));
}

void append32(std::vector<std::uint8_t>& bytes, std::uint32_t value) {
    for (int shift = 0; shift < 32; shift += 8) bytes.push_back(static_cast<std::uint8_t>(value >> shift));
}

void appendText(std::vector<std::uint8_t>& bytes, const char* text) {
    bytes.insert(bytes.end(), text, text + 4);
}

std::vector<std::uint8_t> wav(std::uint16_t channels, std::uint16_t bits = 16, std::uint16_t format = 1) {
    std::vector<std::uint8_t> bytes;
    appendText(bytes, "RIFF");
    append32(bytes, 0);
    appendText(bytes, "WAVE");
    appendText(bytes, "fmt ");
    append32(bytes, 16);
    append16(bytes, format);
    append16(bytes, channels);
    append32(bytes, 48000);
    append32(bytes, 48000 * channels * bits / 8);
    append16(bytes, static_cast<std::uint16_t>(channels * bits / 8));
    append16(bytes, bits);
    appendText(bytes, "data");
    append32(bytes, 8 * channels);
    for (int index = 0; index < 4 * channels; ++index) append16(bytes, static_cast<std::uint16_t>(index * 100));
    const std::uint32_t riffSize = static_cast<std::uint32_t>(bytes.size() - 8);
    for (int index = 0; index < 4; ++index) bytes[4 + index] = static_cast<std::uint8_t>(riffSize >> (index * 8));
    return bytes;
}

struct Call {
    std::string operation;
    AudioCue cue = AudioCue::Engine;
    std::string key;
    AudioPosition position;
};

struct RecordingSink : AudioSink {
    std::vector<Call> calls;
    void play(AudioCue cue, const std::string& key, const AudioPosition& position, bool loop) override {
        calls.push_back({loop ? "loop" : "play", cue, key, position});
    }
    void move(const std::string& key, const AudioPosition& position) override {
        calls.push_back({"move", AudioCue::Engine, key, position});
    }
    void stop(const std::string& key) override {
        calls.push_back({"stop", AudioCue::Engine, key, {}});
    }
    void listener(const AudioPosition& position, const AudioPosition& forward, const AudioPosition& up) override {
        (void)forward;
        (void)up;
        calls.push_back({"listener", AudioCue::Engine, "", position});
    }
};

Ship ship(const std::string& id, double x, bool player = false) {
    Ship result;
    result.id = id;
    result.player = player;
    result.position = {x, 0};
    result.speed = 1;
    result.hullHp = 100;
    result.maxHullHp = 100;
    return result;
}

Snapshot engineSnapshot() {
    Snapshot snapshot;
    snapshot.systemId = "sol";
    snapshot.sequence = 1;
    snapshot.location.kind = "SPACE";
    snapshot.ships.push_back(ship("player", 0, true));
    for (int index = 1; index <= 10; ++index) snapshot.ships.push_back(ship("npc" + std::to_string(index), index * 10));
    snapshot.ships.push_back(ship("stopped", 1));
    snapshot.ships.back().speed = 0;
    return snapshot;
}

std::size_t count(const RecordingSink& sink, const std::string& operation, AudioCue cue) {
    return static_cast<std::size_t>(std::count_if(sink.calls.begin(), sink.calls.end(), [&](const Call& call) {
        return call.operation == operation && call.cue == cue;
    }));
}

void testWavDecode() {
    const auto mono = decodeWav(wav(1));
    expect(mono.channels == 1 && mono.sampleRate == 48000 && mono.bitsPerSample == 16, "PCM16 mono decode");
    expect(mono.pcm.size() == 8, "PCM data preserved");
    const auto stereo = decodeWav(wav(2));
    expect(stereo.channels == 2 && stereo.pcm.size() == 16, "PCM16 stereo decode");
    bool rejected = false;
    try { (void)decodeWav(wav(1, 16, 3)); } catch (const std::runtime_error&) { rejected = true; }
    expect(rejected, "unsupported WAV format rejected");
}

void testEngineSelectionAndStop() {
    RecordingSink sink;
    AudioScene scene(sink);
    auto snapshot = engineSnapshot();
    scene.update(snapshot);
    expect(count(sink, "loop", AudioCue::Engine) == 8, "player plus seven nearest NPC engines");
    expect(sink.calls.front().key == "ship:sol:player", "player engine has priority");
    snapshot.sequence = 2;
    snapshot.ships[1].position.x = 15;
    scene.update(snapshot);
    expect(count(sink, "loop", AudioCue::Engine) == 8, "existing engines do not restart");
    expect(count(sink, "move", AudioCue::Engine) == 8, "active engine positions update");
    snapshot.sequence = 3;
    snapshot.location.kind = "PLANET";
    scene.update(snapshot);
    expect(count(sink, "stop", AudioCue::Engine) == 8, "all engine loops stop outside space");
}

Snapshot combatSnapshot(std::int64_t sequence, double hull, bool broken, bool withShot) {
    Snapshot snapshot;
    snapshot.systemId = "sol";
    snapshot.sequence = sequence;
    snapshot.location.kind = "SPACE";
    auto player = ship("player", 10, true);
    player.position = {10, 20};
    player.modules = {{3, "shield_mk1", true, 100, broken}};
    snapshot.ships.push_back(player);
    auto npc = ship("npc", 30);
    npc.position = {30, 40};
    npc.hullHp = hull;
    snapshot.ships.push_back(npc);
    if (withShot) {
        Combat combat;
        combat.turnNumber = 1;
        combat.resolutionTicksTotal = 100;
        combat.tickRemaining = 95;
        Shot shot;
        shot.shooterId = "player";
        shot.targetId = "npc";
        shot.from = {10, 20};
        shot.to = {30, 40};
        shot.damage = 10;
        shot.volleyIndex = 0;
        shot.delayTicks = 5;
        combat.lastShots = {shot};
        snapshot.combat = combat;
    }
    return snapshot;
}

void testModuleAndCombatCues() {
    RecordingSink sink;
    AudioScene scene(sink, 100);
    scene.update(combatSnapshot(1, 10, false, false));
    scene.update(combatSnapshot(2, 10, true, false));
    scene.update(combatSnapshot(3, 10, true, false));
    expect(count(sink, "play", AudioCue::ModuleBreak) == 1, "module break plays once on transition");

    scene.update(combatSnapshot(4, 0, true, true));
    scene.sampleCombat(0);
    expect(count(sink, "play", AudioCue::Laser) == 1, "laser fires when shot age begins");
    scene.sampleCombat(799);
    expect(count(sink, "play", AudioCue::Hit) == 0, "hit waits for impact tick");
    scene.sampleCombat(800);
    expect(count(sink, "play", AudioCue::Hit) == 1, "hit plays at impact");
    expect(count(sink, "play", AudioCue::Explosion) == 1, "destroyed target explodes once");
    scene.update(combatSnapshot(5, 0, true, true));
    scene.sampleCombat(900);
    expect(count(sink, "play", AudioCue::Laser) == 1, "same shot does not fire twice");
    expect(count(sink, "play", AudioCue::Hit) == 1, "same impact does not repeat");
}

} // namespace

int main() {
    try {
        testWavDecode();
        testEngineSelectionAndStop();
        testModuleAndCombatCues();
        std::cout << "audio_tests: 3 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "audio_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
