#include <cmath>
#include <iostream>
#include <stdexcept>
#include <string>

#include "input/GameInput.h"
#include "presentation/CombatPresentation.h"
#include "presentation/LocationPresentation.h"
#include "timeline/CombatTimelines.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void expectNear(double actual, double expected, double tolerance, const char* message) {
    if (std::abs(actual - expected) > tolerance) throw std::runtime_error(message);
}

Snapshot makeSnapshot() {
    Snapshot snapshot;
    snapshot.systemId = "sol";
    snapshot.sequence = 1;
    snapshot.tick = 100;
    snapshot.worldPhase = "PLANNING";
    snapshot.location.kind = "SPACE";
    snapshot.location.systemId = "sol";

    Ship player;
    player.id = "player";
    player.player = true;
    player.hullHp = 180;
    player.maxHullHp = 200;
    player.weapons = {{2, "laser_mk2", 10, 200, 4, "ENERGY"},
                      {0, "laser_mk1", 8, 100, 3, "ENERGY"}};
    snapshot.ships.push_back(player);
    Ship pirate;
    pirate.id = "pirate";
    pirate.position = {150, 0};
    pirate.hullHp = 100;
    pirate.maxHullHp = 100;
    snapshot.ships.push_back(pirate);

    Body earth;
    earth.id = "earth";
    earth.kind = "PLANET";
    earth.position = {50, 0};
    snapshot.bodies.push_back(earth);
    Body mars;
    mars.id = "mars";
    mars.kind = "PLANET";
    mars.position = {500, 0};
    snapshot.bodies.push_back(mars);
    return snapshot;
}

void testLocationCommandsAndPresentation() {
    auto snapshot = makeSnapshot();
    GameInput input;
    const auto landing = input.onKey(snapshot, Key::L);
    expect(landing.size() == 1 && landing[0].kind == "REQUEST_LANDING",
           "L must request nearest landing");
    expect(landing[0].targetId == "earth", "nearest planet must be selected");

    snapshot.location.pendingLanding = Landing{"earth", 100};
    snapshot.location.landableTargetIds = {"earth"};
    snapshot.tick = 189;
    expect(input.completeLanding(snapshot).empty(), "landing must wait 90 ticks");
    snapshot.tick = 190;
    const auto complete = input.completeLanding(snapshot);
    expect(complete.size() == 1 && complete[0].kind == "COMPLETE_LANDING",
           "landing must complete at 90 ticks");
    expect(input.completeLanding(snapshot).empty(), "landing completion must not repeat");

    snapshot.location.kind = "PLANET";
    snapshot.location.planetId = "earth";
    snapshot.location.facilities = {{"port", "Earth Spaceport", "SPACEPORT", std::nullopt, std::nullopt}};
    const auto location = presentLocation(snapshot);
    expect(location.facilityPips.size() == 1 && location.facilityPips[0].key == 1,
           "planet facility pip");
    expect(location.title.find("Earth Spaceport") != std::string::npos,
           "planet title includes facility");
    expect(input.onKey(snapshot, Key::Number1)[0].kind == "ENTER_FACILITY",
           "number enters facility");
    expect(input.onKey(snapshot, Key::T)[0].kind == "TAKEOFF", "T takes off");
}

void testCombatCommandsAndPresentation() {
    auto snapshot = makeSnapshot();
    GameInput input;
    expect(input.onKey(snapshot, Key::A).empty(), "arm all is local");
    expect(input.armedSlots().size() == 2, "A arms every real weapon");
    const auto assigned = input.onPrimaryClick(snapshot, "pirate", Point{});
    expect(assigned.size() == 3, "first target starts combat and assigns two weapons");
    expect(assigned[0].kind == "START_COMBAT", "start combat precedes targets");
    expect(assigned[1].slotIndex == 0 && assigned[2].slotIndex == 2,
           "weapon commands are sorted by slot");
    expect(input.armedSlots().empty(), "assignment clears local armed slots");

    Combat combat;
    combat.turnNumber = 3;
    combat.resolutionTicksTotal = 60;
    combat.tickRemaining = 12;
    combat.weaponTargets = {{2, "pirate"}, {0, "pirate"}};
    snapshot.combat = combat;
    const auto cleared = input.onKey(snapshot, Key::X);
    expect(cleared.size() == 2 && cleared[0].slotIndex == 0 && cleared[1].slotIndex == 2,
           "X clears all targets in stable order");

    const auto model = presentCombat(snapshot, {}, {}, {});
    expect(model.inCombat && model.hud.turnText == "ХОД 3", "combat HUD turn");
    expect(model.hud.player.has_value() && model.hud.player->currentHp == 180,
           "combat HUD player HP");
    expect(model.slots.size() == 2 && model.slots[0].slotIndex == 0,
           "combat slots sorted");
    expect(!model.slots[0].inRange && model.slots[0].distance.has_value() &&
           model.slots[1].inRange && model.slots[1].distance.has_value(),
           "weapon range presentation uses per-slot ranges");
}

void testCombatTimelines() {
    auto snapshot = makeSnapshot();
    Combat combat;
    combat.turnNumber = 1;
    combat.resolutionTicksTotal = 60;
    combat.tickRemaining = 50;
    Shot shot;
    shot.shooterId = "player";
    shot.targetId = "pirate";
    shot.volleyIndex = 7;
    shot.delayTicks = 2;
    combat.lastShots = {shot};
    snapshot.combat = combat;

    VolleyTimeline volleys;
    volleys.offer(snapshot, 1'000'000'000);
    const auto active = volleys.sample(1'016'666'666);
    expect(active.size() == 1, "elapsed volley must be active");
    expectNear(active[0].ageTicks, 8.5, 0.01, "volley age includes elapsed ticks");

    CombatDestructionTimeline destructions;
    destructions.offer(snapshot, 0);
    snapshot.sequence = 2;
    snapshot.ships[1].hullHp = 0;
    destructions.offer(snapshot, 0);
    const auto destruction = destructions.sample(300'000'000);
    expect(destruction.size() == 1, "destruction starts once");
    expectNear(destruction[0].progress, 0.5, 0.001, "destruction midpoint");
    expect(destructions.sample(601'000'000).empty(), "destruction expires");
}

void testInteractionCommandsAndTheme() {
    auto snapshot = makeSnapshot();
    snapshot.location.kind = "FACILITY";
    Interaction interaction;
    interaction.credits = 1250;
    Dialogue dialogue;
    dialogue.sessionId = "session";
    dialogue.title = "Диспетчер";
    dialogue.choices = {{"yes", "Да", true}};
    interaction.dialogue = dialogue;
    snapshot.interaction = interaction;

    GameInput input;
    expect(input.onKey(snapshot, Key::F2).empty(), "F2 is local");
    expect(input.interactionState().lightTheme, "F2 enables light theme");
    const auto choice = input.onKey(snapshot, Key::Number1);
    expect(choice.size() == 1 && choice[0].kind == "CHOOSE_DIALOGUE",
           "number chooses dialogue");
    expect(input.onKey(snapshot, Key::Enter).empty(), "ACK gate blocks repeated interaction");
    input.acknowledge(CommandAck{1, choice[0].commandId, true, "", ""});
    expect(input.onKey(snapshot, Key::Enter).size() == 1, "ACK releases interaction gate");
}

} // namespace

int main() {
    try {
        testLocationCommandsAndPresentation();
        testCombatCommandsAndPresentation();
        testCombatTimelines();
        testInteractionCommandsAndTheme();
        std::cout << "presentation_tests: 4 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "presentation_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
