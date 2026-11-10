package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

data class Activity @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("kind") val kind: ActivityKind,
    @JsonProperty("title") val title: String,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("steps") val steps: List<Step>,
    @JsonProperty("reward") val reward: Reward = Reward.EMPTY,
    @JsonProperty("source") val source: ActivitySource,
    @JsonProperty("repeatable") val repeatable: Boolean = false,
    @JsonProperty("version") val version: Int = 1,
    @JsonProperty("giverFacilityId") val giverFacilityId: String? = null,
    @JsonProperty("giverNpcId") val giverNpcId: String? = null,
    @JsonProperty("planetId") val planetId: String? = null,
    @JsonProperty("eventKind") val eventKind: String? = null,
    @JsonProperty("eventFactionId") val eventFactionId: String? = null,
    @JsonProperty("returnToGiver") val returnToGiver: Boolean = false,
    @JsonProperty("turnInDialogueId") val turnInDialogueId: String? = null,
    @JsonProperty("turnInFacilityId") val turnInFacilityId: String? = null,
    @JsonProperty("turnInNpcId") val turnInNpcId: String? = null,
    @JsonProperty("tags") val tags: List<String> = emptyList(),
    @JsonProperty("authorLines") val authorLines: Map<String, String> = emptyMap(),
    @JsonProperty("customerLines") val customerLines: Map<String, String> = emptyMap(),
    @JsonProperty("compilerLines") val compilerLines: List<String> = emptyList(),
    @JsonProperty("daySceneVariants") val daySceneVariants: Map<String, String> = linkedMapOf(),
    @JsonProperty("internalFinales") val internalFinales: List<FinaleSpec> = emptyList(),
    @JsonProperty("finaleRules") val finaleRules: List<FinaleRule> = emptyList(),
    @JsonProperty("worldHooks") val worldHooks: WorldHooks? = null,
    @JsonProperty("statConfigId") val statConfigId: String? = null,
    @JsonProperty("socialConfigId") val socialConfigId: String? = null,
    @JsonProperty("sleepOptions") val sleepOptions: List<SleepOption> = emptyList(),
    @JsonProperty("bidSpec") val bidSpec: BidSpec? = null,
    @JsonProperty("maxSleepDebt") val maxSleepDebt: Int = 3,
    @JsonProperty("tips") val tips: List<String> = emptyList(),
    @JsonProperty("ambientEvents") val ambientEvents: Map<String, List<String>> = emptyMap(),
    @JsonProperty("hidden") val hidden: Boolean = false,
    @JsonProperty("inventorySources") val inventorySources: List<ItemSource> = emptyList(),
    @JsonProperty("screenConfig") val screenConfig: ScreenConfig? = null,
    @JsonProperty("stageRules") val stageRules: StageRules? = null,
    @JsonProperty("weeklyReset") val weeklyReset: List<String> = emptyList(),
    /**
     * ACTIVITY Фаза 5: какие механики активны в этом квесте.
     *
     * `null` — поведение до этой фазы: всё включено. Заданный список
     * выключает всё, чего в нём нет — детектив с одним инвентарём
     * не должен выгорать.
     */
    @JsonProperty("mechanics") val mechanics: MechanicsConfig? = null,
    @JsonProperty("repeatCooldownTicks") val repeatCooldownTicks: Long = 0L,
    // TD-196: сколько соцдействий (Choice.isSocial) разрешено за ДЕНЬ.
    // 0 или отрицательное = без ограничений. Влияет только на квесты БЕЗ socialConfigId.
    @JsonProperty("maxSocialPerDay") val maxSocialPerDay: Int = 0,
) {
    init {
        require(id.isNotBlank()) { "Activity.id must not be blank" }
        require(title.isNotBlank()) { "Activity.title must not be blank" }
        require(steps.isNotEmpty()) { "Activity.steps must not be empty" }
        require(version >= 1) { "Activity.version must be >= 1" }
        require(repeatCooldownTicks >= 0L) { "Activity.repeatCooldownTicks must be >= 0" }
    }
    @get:JsonIgnore val firstStep: Step get() = steps.first()
    @get:JsonIgnore val isLore: Boolean get() = kind == ActivityKind.LORE
    @get:JsonIgnore val isWork: Boolean get() = kind == ActivityKind.WORK
    @get:JsonIgnore val isStory: Boolean get() = kind == ActivityKind.STORY
    @get:JsonIgnore val isAvailableAtStation: Boolean get() = source == ActivitySource.STATION && giverFacilityId != null
    @get:JsonIgnore val isAvailableAtPlanet: Boolean get() = source == ActivitySource.PLANET && planetId != null
    @get:JsonIgnore val isAvailableOnEvent: Boolean get() = source == ActivitySource.EVENT && eventKind != null
    @get:JsonIgnore val hasTurnInStep: Boolean get() = returnToGiver
    fun stepById(stepId: String): Step? = steps.find { it.id == stepId }
    @get:JsonIgnore val reachableStepIds: Set<String> get() {
        val result = mutableSetOf<String>()
        steps.forEach { s ->
            s.nextStepId?.let { result += it }
            s.choices.forEach { c -> c.nextStepId?.let { result += it } }
        }
        return result
    }
    @get:JsonIgnore val orphanStepIds: Set<String> get() {
        val reachable = reachableStepIds
        return steps.map { it.id }.filter { it != firstStep.id && it !in reachable }.toSet()
    }
}
