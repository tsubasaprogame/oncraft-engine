#include <cmath>
#include <iostream>
#include <stdexcept>
#include <string>

#include "input/GameInput.h"
#include "presentation/CombatPresentation.h"
#include "presentation/LocationPresentation.h"
#include "presentation/OverlayVisibility.h"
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

    snapshot.ships[0].autopilotTarget = Point{120, 240};
    const auto model = presentCombat(snapshot, {}, {}, {});
    expect(model.autopilot.has_value() && model.autopilot->from.x == 0 &&
           model.autopilot->target.x == 120 && model.autopilot->target.y == 240,
           "player autopilot route must be presented");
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

void testInteractionMouseAndScroll() {
    auto snapshot = makeSnapshot();
    snapshot.location.kind = "FACILITY";
    Interaction interaction;
    ActivitySummary available;
    available.activityId = "delivery";
    available.title = "Доставка";
    available.status = "AVAILABLE";
    available.canAccept = true;
    ActivitySummary ready;
    ready.activityId = "patrol";
    ready.title = "Патруль";
    ready.status = "READY_TO_TURN_IN";
    ready.readyToTurnIn = true;
    ready.canTurnIn = true;
    interaction.activities = {available, ready};
    snapshot.interaction = interaction;

    GameInput input;
    input.interactionState().activitiesOpen = true;
    auto layout = measureInteractionLayout(900, 700, 1800, 4, 0, 0, true);
    input.interactionState().maxBodyScroll = layout.maxBodyScroll;
    input.interactionState().maxChoicesScroll = layout.maxChoicesScroll;
    expect(input.onModalScroll(layout, layout.body.x + 10, layout.body.y + 10, -3),
           "body wheel is consumed");
    expectNear(input.interactionState().bodyScroll, 360, 0.01, "body wheel scrolls by lines");
    expect(input.onModalScroll(layout, layout.choicesViewport.x + 30,
                              layout.choicesViewport.y + 30, -2),
           "choices wheel is consumed");
    expect(input.interactionState().choicesScroll > 0, "choices wheel scrolls choices");

    const auto& choice = layout.choiceRects.front();
    expect(input.onModalMouseMove(layout, choice.x + 5, choice.y + 5),
           "choice hover is modal");
    expect(input.interactionState().hoveredChoiceIndex == 0, "hover tracks choice");
    const auto accepted = input.onModalClick(snapshot, layout, choice.x + 5, choice.y + 5);
    expect(accepted.size() == 1 && accepted[0].kind == "ACCEPT_ACTIVITY",
           "accept pseudo choice click sends dedicated command");
    expect(input.onModalClick(snapshot, layout, choice.x + 5, choice.y + 5).empty(),
           "modal click is ACK gated");
    input.acknowledge(CommandAck{1, accepted[0].commandId, true, "", ""});

    const auto previous = layout.previousActivityRect;
    expect(input.onModalClick(snapshot, layout, previous.x + 5, previous.y + 5).empty(),
           "activity navigation is local");
    expect(input.interactionState().selectedActivityId == "patrol", "previous activity wraps");
    input.onKey(snapshot, Key::Number1);
    input.acknowledge(CommandAck{1, input.interactionState().pendingCommandId, true, "", ""});
    const auto turnIn = input.onKey(snapshot, Key::Number1);
    expect(turnIn.size() == 1 && turnIn[0].kind == "TURN_IN_ACTIVITY",
           "turn-in pseudo choice sends dedicated command");
}

void testInteractionScrollingKeysAndDisabledChoice() {
    auto snapshot = makeSnapshot();
    snapshot.location.kind = "FACILITY";
    Interaction interaction;
    Dialogue dialogue;
    dialogue.sessionId = "scroll";
    dialogue.choices = {{"disabled", "Недоступно", false}, {"next", "Далее", true}};
    interaction.dialogue = dialogue;
    snapshot.interaction = interaction;
    GameInput input;
    input.interactionState().maxBodyScroll = 500;
    input.onKey(snapshot, Key::End);
    expectNear(input.interactionState().bodyScroll, 500, 0.01, "End reaches body end");
    input.onKey(snapshot, Key::PageUp);
    expectNear(input.interactionState().bodyScroll, 260, 0.01, "PageUp scrolls a page");
    input.onKey(snapshot, Key::Home);
    expectNear(input.interactionState().bodyScroll, 0, 0.01, "Home returns to start");
    expect(input.onKey(snapshot, Key::Number1).empty(), "disabled choice cannot activate");
    input.onKey(snapshot, Key::Down);
    expect(input.interactionState().focusedChoiceIndex == 1, "focus skips disabled choice");
    expect(input.onKey(snapshot, Key::Enter).size() == 1, "focused enabled choice activates");
}

void testEmptyActivitiesPresentation() {
    auto snapshot = makeSnapshot();
    snapshot.location.kind = "FACILITY";
    snapshot.location.facilityId = "port";
    Interaction interaction;
    Dialogue dialogue;
    dialogue.sessionId = "empty-session";
    dialogue.title = "Диспетчер";
    dialogue.body = "Выберите задание.";
    dialogue.choices = {{"ok", "Понятно", true}};
    interaction.dialogue = dialogue;
    snapshot.interaction = interaction;

    GameInput input;
    input.interactionState().activitiesOpen = true;
    const auto model = presentInteraction(snapshot, input.interactionState());
    expect(model.has_value(), "empty activities must render an explicit empty state");
    expect(model->title == "Задания", "empty activities keeps the activities title");
    expect(!model->body.empty(), "empty activities needs body text");
    expect(model->choices.empty(), "empty activities must not invent choices");
    expect(!model->activityNavigation, "empty activities has no navigation");
}

void testOverlayVisibility() {
    LocationModel location;
    CombatModel combat;
    expect(!hasOverlayContent(location, nullptr, nullptr), "empty space needs no overlay");
    expect(!hasOverlayContent(location, &combat, nullptr), "idle combat presentation needs no overlay");

    InteractionModel interaction;
    expect(hasOverlayContent(location, nullptr, &interaction), "interaction needs overlay");

    location.landingProgress = 1;
    expect(hasOverlayContent(location, nullptr, nullptr), "landing progress needs overlay");
    location = {};
    location.facilityPips.push_back({});
    expect(hasOverlayContent(location, nullptr, nullptr), "facility pips need overlay");
    location = {};

    combat.inCombat = true;
    expect(hasOverlayContent(location, &combat, nullptr), "combat HUD needs overlay");
    expect(hasDynamicOverlayContent(location, &combat, nullptr), "combat HUD stays dynamic");
    combat = {};
    combat.autopilot = AutopilotRouteModel{};
    expect(hasOverlayContent(location, &combat, nullptr), "autopilot route needs overlay");
    combat = {};
    combat.slotPips.push_back({});
    expect(hasOverlayContent(location, &combat, nullptr), "weapon pips need overlay");
    combat = {};
    combat.targetMarkers.push_back({});
    expect(hasOverlayContent(location, &combat, nullptr), "target markers need overlay");
    expect(hasDynamicOverlayContent(location, &combat, nullptr), "target markers stay dynamic");
    combat = {};
    combat.rangeRings.push_back({});
    expect(hasOverlayContent(location, &combat, nullptr), "range rings need overlay");
    expect(hasDynamicOverlayContent(location, &combat, nullptr), "range rings stay dynamic");
    combat = {};
    combat.beams.push_back({});
    expect(hasOverlayContent(location, &combat, nullptr), "beams need overlay");
    expect(hasDynamicOverlayContent(location, &combat, nullptr), "beams stay dynamic");
    combat = {};
    combat.destructions.push_back({});
    expect(hasOverlayContent(location, &combat, nullptr), "destructions need overlay");
    expect(hasDynamicOverlayContent(location, &combat, nullptr), "destructions stay dynamic");

    combat = {};
    combat.slotPips.push_back({});
    LocationModel cachedLocation = location;
    CombatModel cachedCombat = combat;
    expect(!hasDynamicOverlayContent(location, &combat, nullptr), "weapon pips are static");
    expect(hasSameStaticOverlayContent(location, &combat, cachedLocation, &cachedCombat),
           "unchanged static overlay can be cached");
    combat.ships.push_back({"ship", {100, 200}, 1.0f});
    expect(hasSameStaticOverlayContent(location, &combat, cachedLocation, &cachedCombat),
           "offscreen ship state does not invalidate static pips");
    combat.slotPips[0].ordinal = 3;
    expect(!hasSameStaticOverlayContent(location, &combat, cachedLocation, &cachedCombat),
           "pip change invalidates cached overlay");
    combat = cachedCombat;
    location.landingProgress = 4;
    expect(!hasSameStaticOverlayContent(location, &combat, cachedLocation, &cachedCombat),
           "landing progress invalidates cached overlay");
    expect(hasDynamicOverlayContent(location, &combat, &interaction), "interaction stays dynamic");
    location = cachedLocation;
    combat.autopilot = AutopilotRouteModel{};
    expect(hasDynamicOverlayContent(location, &combat, nullptr), "autopilot stays dynamic");
}

} // namespace

int main() {
    try {
        testLocationCommandsAndPresentation();
        testCombatCommandsAndPresentation();
        testCombatTimelines();
        testInteractionCommandsAndTheme();
        testInteractionMouseAndScroll();
        testInteractionScrollingKeysAndDisabledChoice();
        testEmptyActivitiesPresentation();
        testOverlayVisibility();
        std::cout << "presentation_tests: 8 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "presentation_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
