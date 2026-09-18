package org.oncraft.core.errors

sealed class OnCraftError(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause) {
    class ParseError(message: String, cause: Throwable? = null) : OnCraftError(message, cause)
    class ValidationError(message: String, cause: Throwable? = null) : OnCraftError(message, cause)
    class EngineError(message: String, cause: Throwable? = null) : OnCraftError(message, cause)
    open class FormulaError(message: String, cause: Throwable? = null) : OnCraftError(message, cause)
    class SourceError(message: String, cause: Throwable? = null) : OnCraftError(message, cause)

    open class GalaxyError(message: String, cause: Throwable? = null) : OnCraftError(message, cause)
    class NotEnoughFuel(message: String, cause: Throwable? = null) : GalaxyError(message, cause)
    class RouteNotFound(message: String, cause: Throwable? = null) : GalaxyError(message, cause)
    class SystemNotFound(message: String, cause: Throwable? = null) : GalaxyError(message, cause)
    class PlanetNotFound(message: String, cause: Throwable? = null) : GalaxyError(message, cause)
    class FacilityNotFound(message: String, cause: Throwable? = null) : GalaxyError(message, cause)
    class WrongLocation(message: String, cause: Throwable? = null) : GalaxyError(message, cause)

    open class PlayerError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class InsufficientFunds(message: String, cause: Throwable? = null)
        : PlayerError(message, cause)
    class InsufficientItems(message: String, cause: Throwable? = null)
        : PlayerError(message, cause)
    class InvalidAmount(message: String, cause: Throwable? = null)
        : PlayerError(message, cause)
    class PlayerNotFound(message: String, cause: Throwable? = null)
        : PlayerError(message, cause)
    class VersionMismatch(message: String, cause: Throwable? = null)
        : PlayerError(message, cause)

    open class MultiplayerError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class NotYourTurn(message: String) : MultiplayerError(message)
    class PlayerNotInGame(message: String) : MultiplayerError(message)
    class InvalidMode(message: String) : MultiplayerError(message)
    class NoActiveMultiplayer(message: String) : MultiplayerError(message)

    open class TemplateError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class TemplateNotFound(message: String) : TemplateError(message)
    class InvalidTemplate(message: String, cause: Throwable? = null) : TemplateError(message, cause)

    open class EventError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class EventDeliveryFailed(message: String, cause: Throwable? = null)
        : EventError(message, cause)
    class EventStoreFailed(message: String, cause: Throwable? = null)
        : EventError(message, cause)

    open class ItemError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class ItemNotFound(message: String) : ItemError(message)
    class ItemStackOverflow(message: String) : ItemError(message)
    class InvalidItemCount(message: String) : ItemError(message)

    open class InventoryError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class InventoryFull(message: String) : InventoryError(message)
    class ItemStackNotFound(message: String) : InventoryError(message)
    class NotEnoughItems(message: String) : InventoryError(message)

    open class CharacterError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class CharacterNotFound(message: String) : CharacterError(message)
    class InvalidCharacterStats(message: String) : CharacterError(message)

    open class ShipError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class ShipNotFound(message: String) : ShipError(message)
    class InvalidShipStats(message: String) : ShipError(message)
    class InsufficientFuel(message: String) : ShipError(message)

    open class SaveError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class MigrationFailed(message: String, cause: Throwable? = null)
        : SaveError(message, cause)
    class UnsupportedSaveVersion(message: String) : SaveError(message)

    open class BlueprintError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class BlueprintNotFound(message: String) : BlueprintError(message)
    class InvalidBlueprint(message: String, cause: Throwable? = null)
        : BlueprintError(message, cause)
    class BlueprintSpawnFailed(message: String, cause: Throwable? = null)
        : BlueprintError(message, cause)

    open class GridError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class OutOfBounds(message: String) : GridError(message)
    class InvalidGridSize(message: String) : GridError(message)
    class LocationNotFound(message: String) : GridError(message)

    open class SystemStateError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class ShipNotInSystem(message: String) : SystemStateError(message)

    open class MissionError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class MissionNotFound(message: String) : MissionError(message)
    class MissionAlreadyAccepted(message: String) : MissionError(message)
    class MissionPrerequisiteNotMet(message: String) : MissionError(message)
    class MissionNotComplete(message: String) : MissionError(message)

    open class DialogueError(message: String, cause: Throwable? = null)
        : OnCraftError(message, cause)
    class DialogueNotFound(message: String) : DialogueError(message)
    class DialogueNodeNotFound(message: String) : DialogueError(message)
    class DialogueChoiceNotFound(message: String) : DialogueError(message)
    class DialogueConditionFailed(message: String) : DialogueError(message)
    class DialogueActionFailed(message: String) : DialogueError(message)
}
