package org.oncraft.render.bridge

import kotlinx.coroutines.CancellationException
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.PlaceholderContext
import org.oncraft.activity.model.PlaceholderResolver
import org.oncraft.activity.model.Reward
import org.oncraft.activity.model.RichText
import org.oncraft.app.slices.session.MarketSlices
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueEngineAPI
import org.oncraft.dialogue.engine.DialogueExecutionResult
import org.oncraft.dialogue.engine.DialogueSession
import org.oncraft.faction.model.FactionRegistry
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.engine.RefuelPricing
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.market.engine.BuyResult
import org.oncraft.market.engine.MarketAccess
import org.oncraft.market.engine.SellResult
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderActivitySummary
import org.oncraft.render.api.RenderCargo
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderDialogue
import org.oncraft.render.api.RenderFuel
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderItemReward
import org.oncraft.render.api.RenderMarket
import org.oncraft.render.api.RenderMarketOffer
import org.oncraft.render.api.RenderPlayer
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderRichText
import org.oncraft.render.api.RenderReward
import org.oncraft.render.api.RenderTextSegment
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestSnapshot
import org.oncraft.session.api.quest.QuestStatus
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.template.model.NpcTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.math.roundToLong

/** Renderer-facing owner of interaction commands, dialogue identity and projection. */
class InteractionBoundary(
    private val interactions: InteractionSession,
    private val quests: QuestSession,
    private val activities: ActivitySlices,
    private val players: PlayerEngine,
    private val dialogues: DialogueEngineAPI,
    private val galaxy: GalaxyEngineAPI,
    private val activityRegistry: ActivityRegistry,
    private val markets: MarketSlices,
    private val templateRegistry: TemplateRegistry? = null,
    private val factionRegistry: FactionRegistry? = null,
) {
    private var cached = RenderInteraction(credits = 0)
    private var activeDialogueSessionId: String? = null

    suspend fun dispatch(command: RenderCommand, tick: Long = 0L): Result<*> = when (command.kind) {
        RenderCommandKind.START_HUB_DIALOGUE -> startHubDialogue()
        RenderCommandKind.CHOOSE_DIALOGUE -> chooseDialogue(command.sessionId!!, command.choiceId!!)
        RenderCommandKind.CLOSE_DIALOGUE -> closeDialogue(command.sessionId!!)
        RenderCommandKind.BUY_MARKET_ITEM -> buyMarketItem(command, tick)
        RenderCommandKind.SELL_MARKET_ITEM -> sellMarketItem(command, tick)
        RenderCommandKind.REFUEL -> refuel(tick)
        RenderCommandKind.ACCEPT_ACTIVITY,
        RenderCommandKind.CHOOSE_ACTIVITY,
        RenderCommandKind.TURN_IN_ACTIVITY,
        -> dispatchActivity(command)
        else -> error("Not an interaction command: ${command.kind}")
    }

    suspend fun refresh(): RenderProtocolError? = try {
        activities.awaitIdle()
        val player = players.current().getOrThrow() as? PlayerState.Active
            ?: error("Player is not active")
        val location = galaxy.current().getOrThrow()
        val market = location.currentFacilityId?.let { markets.market(it) }
        val session = activeDialogueSessionId?.let(dialogues::getSession)
        if (activeDialogueSessionId != null && session == null) {
            activeDialogueSessionId = null
        }
        val dialogueContext = placeholderContext(player, quest = null, day = 1)
        val dialogue = session?.let { active ->
            val node = active.dialogue.findNode(active.state.currentNodeId)
                ?: error("Dialogue node not found: ${active.state.currentNodeId}")
            val title = resolveRich(active.dialogue.title, dialogueContext)
            val speaker = resolveRich(node.speaker, dialogueContext)
            val body = resolveRich(node.text, dialogueContext)
            RenderDialogue(
                sessionId = active.sessionId,
                dialogueId = active.dialogueId,
                npcId = active.npcId,
                title = title.plain,
                speaker = speaker.plain,
                body = body.plain,
                imageId = null,
                choices = interactions.dialogueChoices(active.sessionId).getOrThrow().map { choice ->
                    val text = resolveRich(choice.text, dialogueContext)
                    RenderChoice(choice.id, text.plain, richText = text.rich)
                },
                terminal = node.isTerminal,
                richTitle = title.rich,
                richSpeaker = speaker.rich,
                richBody = body.rich,
            )
        }
        val projectedActivities = activityRegistry.all().mapNotNull { activity ->
            if (activity.hidden) return@mapNotNull null
            val quest = quests.snapshot(activity.id)
            if (!isMember(activity, quest, location.currentFacilityId)) {
                return@mapNotNull null
            }
            projectActivity(activity, quest, player)
        }
        val playerTier = player.activeShip?.hullId
            ?.let { Regex("(mk\\d)").find(it)?.groupValues?.get(1) }
        val projectedMarket = market?.let { currentMarket ->
            RenderMarket(
                offers = currentMarket.tabs.flatMap { tab ->
                    tab.offers.map { offer ->
                        RenderMarketOffer(
                            templateId = offer.templateId,
                            kind = offer.kind.name,
                            price = offer.price,
                            ownedCount = player.inventory.totalCount(offer.templateId),
                            stock = offer.stock,
                            sellPrice = (offer.price * currentMarket.sellMultiplier).roundToLong(),
                            sellableInstanceIds = player.inventory.findByTemplate(offer.templateId)
                                .map { it.id }
                                .sorted(),
                            canBuy = offer.stock != 0 && player.activeShip?.hullId != null &&
                                player.credits >= offer.price &&
                                MarketAccess.canBuy(player, tab, offer, playerTier, currentMarket.factionId),
                        )
                    }
                },
            )
        }
        cached = RenderInteraction(
            credits = player.credits,
            player = RenderPlayer(
                playerId = player.playerId,
                name = player.name,
                reputation = player.reputation,
            ),
            dialogue = dialogue,
            activities = projectedActivities,
            market = projectedMarket,
            fuel = projectFuel(location),
            cargo = projectCargo(player),
        )
        null
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        RenderProtocolError(
            code = "INTERACTION_REFRESH_FAILED",
            message = error.message ?: "Failed to refresh interaction",
        )
    }

    fun current(): RenderInteraction = cached

    suspend fun invalidateDialogue() {
        val sessionId = activeDialogueSessionId
        activeDialogueSessionId = null
        if (sessionId != null) interactions.closeDialogue(sessionId)
    }

    private suspend fun buyMarketItem(command: RenderCommand, tick: Long): Result<*> {
        val facilityId = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value.currentFacilityId
                ?: return Result.Failure(OnCraftError.WrongLocation("Market purchase requires a facility"))
        }
        return when (val result = markets.buy(facilityId, command.targetId!!, command.quantity!!, tick)) {
            is BuyResult.Success -> Result.Success(Unit)
            else -> Result.Failure(
                OnCraftError.ValidationError("Market purchase rejected: ${result::class.simpleName}"),
            )
        }
    }

    private suspend fun projectFuel(location: GalaxyState): RenderFuel {
        val capacity = galaxy.galaxy().getOrThrow().startFuel
        val missing = capacity - location.fuel
        return RenderFuel(
            amount = location.fuel,
            capacity = capacity,
            refuelCost = RefuelPricing.costOf(missing),
            canRefuel = missing > 0 && currentSpaceport(location) != null,
        )
    }

    private fun projectCargo(player: PlayerState.Active): RenderCargo? {
        val ship = player.activeShip ?: return null
        return RenderCargo(
            used = player.inventory.all().sumOf { it.count },
            capacity = ship.cargoCapacity,
        )
    }

    private suspend fun currentSpaceport(location: GalaxyState): Facility? {
        val facilityId = location.currentFacilityId ?: return null
        val body = galaxy.currentCelestialBody().getOrThrow() ?: return null
        return body.facilities.firstOrNull { it.id == facilityId && it.type == FacilityType.SPACEPORT }
    }

    private suspend fun refuel(tick: Long): Result<*> {
        val location = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        if (currentSpaceport(location) == null) {
            return Result.Failure(OnCraftError.WrongLocation("Refuel requires a spaceport"))
        }
        val missing = galaxy.galaxy().getOrThrow().startFuel - location.fuel
        if (missing <= 0) {
            return Result.Failure(OnCraftError.ValidationError("Fuel tank is already full"))
        }
        val cost = RefuelPricing.costOf(missing)
        when (val paid = players.spendCredits(cost, tick)) {
            is Result.Failure -> return paid
            is Result.Success -> Unit
        }
        val refueled = galaxy.refuel()
        if (refueled is Result.Failure) {
            players.addCredits(cost, tick)
        }
        return refueled
    }

    private suspend fun sellMarketItem(command: RenderCommand, tick: Long): Result<*> {
        val facilityId = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value.currentFacilityId
                ?: return Result.Failure(OnCraftError.WrongLocation("Market sale requires a facility"))
        }
        return when (val result = markets.sell(facilityId, command.targetId!!, command.quantity!!, tick)) {
            is SellResult.Success -> Result.Success(Unit)
            else -> Result.Failure(
                OnCraftError.ValidationError("Market sale rejected: ${result::class.simpleName}"),
            )
        }
    }

    private suspend fun startHubDialogue(): Result<*> {
        if (activeDialogueSessionId != null) return Result.Success(Unit)
        val facilityId = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value.currentFacilityId
                ?: return Result.Failure(OnCraftError.WrongLocation("Dialogue requires a facility"))
        }
        val body = when (val current = galaxy.currentCelestialBody()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        val facility = body?.facilities?.firstOrNull { it.id == facilityId }
            ?: return Result.Failure(OnCraftError.WrongLocation("Current facility not found: $facilityId"))
        val dialogueId = facility.hubDialogueId
        val npcId = facility.hubNpcId
        if (dialogueId == null || npcId == null) {
            return Result.Failure(OnCraftError.WrongLocation("Facility has no hub dialogue: $facilityId"))
        }
        val result = interactions.startDialogue(dialogueId, npcId)
        if (result is Result.Success) {
            activeDialogueSessionId = (result.value as DialogueSession).sessionId
        }
        return result
    }

    private suspend fun chooseDialogue(sessionId: String, choiceId: String): Result<DialogueExecutionResult> {
        val result = interactions.chooseDialogue(sessionId, choiceId)
        if (result is Result.Success && result.value.nextNodeId == null && activeDialogueSessionId == sessionId) {
            activeDialogueSessionId = null
        }
        return result
    }

    private suspend fun closeDialogue(sessionId: String): Result<Unit> {
        val result = interactions.closeDialogue(sessionId)
        if (result is Result.Success && activeDialogueSessionId == sessionId) {
            activeDialogueSessionId = null
        }
        return result
    }

    private suspend fun dispatchActivity(command: RenderCommand): Result<*> {
        val activityId = command.targetId!!
        when (command.kind) {
            RenderCommandKind.ACCEPT_ACTIVITY -> {
                if (!interactions.activityEligibility(activityId).canAccept) {
                    return interactions.acceptActivity(activityId)
                }
            }
            RenderCommandKind.TURN_IN_ACTIVITY -> {
                if (!interactions.activityEligibility(activityId).canTurnIn) {
                    return interactions.turnInActivity(activityId)
                }
            }
            else -> Unit
        }
        val revision = quests.snapshot(activityId).revision
        val questCommand = when (command.kind) {
            RenderCommandKind.ACCEPT_ACTIVITY -> QuestCommand.Accept(command.commandId, activityId, revision)
            RenderCommandKind.CHOOSE_ACTIVITY -> QuestCommand.Choose(
                commandId = command.commandId,
                activityId = activityId,
                expectedRevision = revision,
                choiceId = command.choiceId!!,
            )
            RenderCommandKind.TURN_IN_ACTIVITY -> QuestCommand.CompleteTurnIn(
                command.commandId,
                activityId,
                revision,
            )
            else -> error("Not an activity command: ${command.kind}")
        }
        val outcome = quests.dispatch(questCommand)
        if (outcome.accepted) return Result.Success(Unit)
        val action = when (command.kind) {
            RenderCommandKind.ACCEPT_ACTIVITY -> "accept activity $activityId"
            RenderCommandKind.CHOOSE_ACTIVITY -> "choose ${command.choiceId} for activity $activityId"
            RenderCommandKind.TURN_IN_ACTIVITY -> "turn in activity $activityId"
            else -> error("Not an activity command: ${command.kind}")
        }
        return Result.Failure(OnCraftError.DialogueActionFailed("Cannot $action"))
    }

    private fun isMember(activity: Activity, quest: QuestSnapshot, currentFacilityId: String?): Boolean {
        if (quest.status == QuestStatus.ACTIVE) return true
        if (activity.giverFacilityId == null || activity.giverFacilityId != currentFacilityId) return false
        return activity.repeatable || quest.status != QuestStatus.COMPLETED
    }

    private suspend fun projectActivity(
        activity: Activity,
        quest: QuestSnapshot,
        player: PlayerState.Active,
    ): RenderActivitySummary {
        val step = quest.currentStepId?.let(activity::stepById)
        val eligibility = interactions.activityEligibility(activity.id)
        val context = placeholderContext(player, quest, step?.day?.takeIf { it > 0 } ?: 1)
        val title = resolveRich(activity.title, context)
        val body = resolveRich(activity.description, context)
        val objective = step?.objective?.text?.let { resolveRich(it, context) }
        val choices = quest.choices.mapNotNull { choice ->
            if (choice.hideIfLocked && !choice.available) {
                null
            } else {
                val text = resolveRich(choice.text, context)
                RenderChoice(
                    id = choice.id,
                    text = text.plain,
                    enabled = choice.available,
                    richText = text.rich,
                )
            }
        }
        return RenderActivitySummary(
            activityId = activity.id,
            title = title.plain,
            body = body.plain,
            objective = objective?.plain,
            status = when {
                quest.status == QuestStatus.ACTIVE && quest.readyToTurnIn -> RenderActivityStatus.READY_TO_TURN_IN
                quest.status == QuestStatus.ACTIVE -> RenderActivityStatus.ACTIVE
                else -> RenderActivityStatus.AVAILABLE
            },
            readyToTurnIn = quest.readyToTurnIn,
            canAccept = eligibility.canAccept,
            canTurnIn = eligibility.canTurnIn,
            currentStepId = quest.currentStepId,
            progress = quest.progress,
            imageId = step?.imageId,
            choices = choices,
            reward = activity.reward.toRenderReward(),
            richTitle = title.rich,
            richBody = body.rich,
            richObjective = objective?.rich,
        )
    }

    /**
     * Контекст подстановок для текста диалога и активностей.
     *
     * Домен резолвит Lua-плейсхолдеры до протокола: клиент получает готовый
     * plain-текст и rich-сегменты, поэтому старые клиенты и новые видят
     * одинаковые значения.
     */
    private fun placeholderContext(
        player: PlayerState.Active,
        quest: QuestSnapshot?,
        day: Int,
    ): PlaceholderContext = object : PlaceholderContext {
        override fun credits(): Long? = player.credits

        override fun reputation(factionId: String): Int? = player.reputation[factionId]

        override fun flag(flag: String): Boolean = flag in player.flags

        override fun item(itemId: String): Int? = quest?.questStats?.get("inv:$itemId") ?: 0

        override fun stat(statId: String): Int? = quest?.questStats?.get(statId)

        override fun day(): Int? = day

        override fun npcName(npcId: String): String? =
            (templateRegistry?.get(npcId) as? NpcTemplate)?.name

        override fun factionName(factionId: String): String? = factionRegistry?.get(factionId)?.name
    }

    private fun resolveRich(text: String, context: PlaceholderContext): ResolvedRich {
        val rich = RichText.fromResolved(PlaceholderResolver.resolve(text, context))
        return ResolvedRich(
            plain = rich.plain,
            rich = rich.takeUnless { it.isPlainDefault }?.toRenderRichText(),
        )
    }

    private fun RichText.toRenderRichText(): RenderRichText = RenderRichText(
        segments = segments.map { segment ->
            RenderTextSegment(
                text = segment.text,
                token = segment.token.wire,
                bold = segment.bold,
            )
        },
    )

    private data class ResolvedRich(val plain: String, val rich: RenderRichText?)

    private fun Reward.toRenderReward(): RenderReward = RenderReward(
        credits = credits,
        items = items.map { RenderItemReward(it.itemId, it.count) },
        reputation = reputation,
        unlocks = unlocks,
        nextActivityIds = nextActivities,
    )
}
