package org.oncraft.activity.engine
import org.oncraft.activity.model.*
import org.oncraft.event.model.GameEvent
private const val CHAT_LOG_LIMIT = 60
data class NpcQuestFacts(val race: String, val archetype: String, val hasHiddenMotive: Boolean)
class ActivityEngine(private val registry: ActivityRegistry, private val statConfigs: Map<String, org.oncraft.stat.model.StatConfig> = emptyMap(), private val locationProvider: ((String) -> Boolean)? = null, private val npcFactsProvider: ((String) -> NpcQuestFacts?)? = null) {
companion object {
const val BURNOUT_CAP=200; const val BURNOUT_LETHAL=105; private const val BURNOUT_PER_NIGHT=25; const val DAY_KEY="current_day"; const val NIGHT_SIMULATED_KEY="night_simulated_day"; const val DAYS_PER_WEEK=7
val SYSTEM_QUEST_STATS=setOf(DAY_KEY,NIGHT_SIMULATED_KEY)
private val QUEST_ACTION_TYPES=setOf(ActionType.ADD_QUEST_STAT,ActionType.SET_QUEST_MODE,ActionType.ROLL_QUEST_MODE,ActionType.STAT_ACTION,ActionType.SET_RESOURCE,ActionType.ADD_RESOURCE,ActionType.NO_SLEEP,ActionType.ADVANCE_DAY,ActionType.ROLL_RANDOM)
private val RESERVED=listOf(QuestInventory.ITEM_PREFIX,QuestInventory.APPLIED_PREFIX,QuestInventory.CHECK_PREFIX)
private fun reserved(k:String)=RESERVED.any{k.startsWith(it)}
private fun max(r:String)=if(r=="burnout") BURNOUT_CAP else 100
}
private fun initialQuestStats(a:Activity):Map<String,Int>{val c=statConfigs[a.statConfigId]?:return emptyMap();val s=mutableMapOf<String,Int>();c.schema.parameters.forEach{s[it.id.raw]=it.start};c.resources.resources.forEach{s[it.id.raw]=it.start};return s}
fun start(activityId:String,currentState:ActivityState,currentTick:Long,playerFlags:Set<String> = emptySet()):ActivityState{if(currentState.isActive(activityId))return currentState;val a=registry.get(activityId)?:return currentState;if(!a.repeatable&&currentState.isCompleted(activityId))return currentState;val first=a.firstStep;val start=if(first.condition.type==ConditionType.FLAG_NOT_SET&&playerFlags.contains(first.condition.flag?:"")&&first.nextStepId!=null)first.nextStepId else first.id;val active=ActiveActivity(activityId=a.id,currentStepId=start?:first.id,startedAtTick=currentTick,registryVersion=a.version,questStats=initialQuestStats(a),currentStepStartedAtTick=currentTick).let{entered(it,first)}.withVisit(start?:first.id);return currentState.withActive(active)}
fun abandon(activityId:String,currentState:ActivityState)=currentState.withoutActive(activityId)
fun submitInput(activityId:String,rawValue:String,currentState:ActivityState):ActivityState{val active=currentState.findActive(activityId)?:return currentState;val a=registry.get(activityId)?:return currentState;val step=a.stepById(active.currentStepId)?:return currentState;val spec=step.input?:return currentState;val value=spec.normalize(rawValue)?:return currentState;val updated=if(spec.numeric){val n=value.toIntOrNull()?:return currentState;active.copy(questStats=active.questStats+(spec.stat to n))}else active.withStringStat(spec.stat,value);return currentState.withActive(updated)}
fun completeMinigame(activityId:String,outcome:String,currentState:ActivityState,currentTick:Long,playerId:String,playerFlags:Set<String> = emptySet()):ProgressResult{val active=currentState.findActive(activityId)?:return ProgressResult.noChange(currentState);val a=registry.get(activityId)?:return ProgressResult.noChange(currentState);val step=a.stepById(active.currentStepId)?:return ProgressResult.noChange(currentState);val ref=step.minigame?:return ProgressResult.noChange(currentState);val actions=when(outcome.lowercase()){"win"->ref.onWin;"lose"->ref.onLose;"abort"->ref.onAbort;else->return ProgressResult.noChange(currentState)};val(qa,pa)=actions.partition{it.type in QUEST_ACTION_TYPES};var state=applyQuestActions(currentState,activityId,qa,playerId,currentTick);val flags=actions.filter{it.type==ActionType.SET_FLAG}.mapNotNull{it.key};val next=resolveNextStepId(step,state.active[activityId]?:active,playerFlags+flags,null)?:step.nextStepId;val events=mutableListOf<GameEvent>();if(next!=null){state=state.withActive(entered((state.active[activityId]?:active).copy(currentStepId=next,progress=0,currentStepStartedAtTick=currentTick),a.stepById(next)).withVisit(next));events+=ActivityEventFactory.stepCompleted(playerId,activityId,step.id,next,currentTick)}else{state=if(a.returnToGiver)state.markReadyToTurnIn(activityId)else state.withCompleted(activityId);events+=ActivityEventFactory.completed(playerId,a,a.reward,currentTick)};return ProgressResult(state,events,pa.filter{it.type==ActionType.SET_FLAG},emptyList(),true)}
fun chooseStep(
    activityId: String,
    choiceId: String,
    currentState: ActivityState,
    currentTick: Long,
    playerId: String,
    playerFlags: Set<String> = emptySet(),
    itemHeldProvider: ((String, String) -> Boolean)? = null,
    visitedStepsProvider: ((String) -> Boolean)? = null,
): ProgressResult {
    val active = currentState.findActive(activityId) ?: return ProgressResult.noChange(currentState)
    val activity = registry.get(activityId) ?: return ProgressResult.noChange(currentState)
    val step = activity.stepById(active.currentStepId) ?: return ProgressResult.noChange(currentState)
    if (!step.hasChoices) return ProgressResult.noChange(currentState)
    val choice = step.choiceById(choiceId) ?: return ProgressResult.noChange(currentState)
    if (!isChoiceAvailable(activity, active, choice, playerFlags, itemHeldProvider, visitedStepsProvider)) {
        return ProgressResult.noChange(currentState)
    }

    val events = mutableListOf<GameEvent>()
    val actions = mutableListOf<Action>()
    val rewards = mutableListOf<Reward>()
    val (questActions, playerActions) = (step.onComplete + choice.onComplete)
        .partition { it.type in QUEST_ACTION_TYPES }
    actions += step.onComplete.filter { it.type == ActionType.SET_FLAG }
    actions += choice.onComplete.filter { it.type == ActionType.SET_FLAG }
    var state = applyQuestActions(currentState, activityId, questActions, playerId, currentTick)
    val rng = kotlin.random.Random("${activityId}|${step.id}|$choiceId".hashCode())
    if (rng.nextInt(100) < 15) {
        val reactions = generateBotReactionToAction(choiceId, step.day, rng)
        if (reactions.isNotEmpty()) {
            val fresh = state.active[activityId] ?: active
            state = state.withActive(
                fresh.copy(chatLog = (fresh.chatLog + reactions).takeLast(CHAT_LOG_LIMIT))
            )
        }
    }
    state = checkBurnoutDeath(state, activityId, activity)
    actions += playerActions
    events += ActivityEventFactory.stepCompleted(playerId, activityId, step.id, choice.nextStepId, currentTick)

    val dayOfStep = step.day
    val socialFlagKey = "social_used_day_$dayOfStep"
    if (choice.isSocial && dayOfStep > 0) {
        val freshActive = state.active[activityId] ?: active
        val used = freshActive.questStats[socialFlagKey] ?: 0
        state = state.withActive(
            freshActive.copy(
                questStats = freshActive.questStats + (socialFlagKey to used + 1)
            )
        )
    }

    state = if (choice.nextStepId == null) {
        if (activity.returnToGiver) {
            state.markReadyToTurnIn(activityId)
        } else {
            rewards += activity.reward
            events += ActivityEventFactory.completed(playerId, activity, activity.reward, currentTick)
            state.withCompleted(activityId)
        }
    } else {
        val fresh = state.active[activityId] ?: active
        var next = choice.nextStepId!!
        if (next.contains("_evening") && (fresh.questStats["can_do_evening"] ?: 1) == 0) {
            next = next.replace("_evening", "_night")
        }
        val target = targetDayForTransition(activity, fresh, next)
        val (botStats, questStats, chatLog) = simulateNightOnce(fresh, target)
        state.withActive(
            entered(
                fresh.copy(
                    currentStepId = next,
                    progress = 0,
                    currentStepStartedAtTick = currentTick,
                    botStats = botStats,
                    questStats = questStats,
                    chatLog = chatLog,
                ),
                activity.stepById(next),
            ).withVisit(next)
        )
    }
    return ProgressResult(state, events, actions, rewards, true)
}
fun progress(event:GameEvent,currentState:ActivityState,currentTick:Long,playerId:String,itemChecker:ItemChecker=ItemChecker.NONE,playerFlags:Set<String> = emptySet(),itemHeldProvider:((String,String)->Boolean)?=null):ProgressResult{var state=currentState;var advanced=false;val actions=mutableListOf<Action>();val rewards=mutableListOf<Reward>();val events=mutableListOf<GameEvent>();for((id,active)in state.active.toMap()){val a=registry.get(id)?:continue;var stalled=false;val step=a.stepById(active.currentStepId)?:continue;if(matchTargetLost(step.condition,event)){val failure=step.condition.failureNextStepId;state=if(failure==null)state.withoutActive(id)else state.withActive(active.copy(currentStepId=failure,progress=0,currentStepStartedAtTick=currentTick).withVisit(failure));events+=ActivityEventFactory.stepCompleted(playerId,id,step.id,failure,currentTick);advanced=true;continue};if(!(matchCondition(step.condition,event,itemChecker,active,currentTick,playerId)||conditionHoldsNow(step.condition,active)))continue;val progress=active.progress+1;val required=if(step.condition.type==ConditionType.KILL)step.condition.count.coerceAtLeast(1)else 1;if(progress>=required){val(qa,pa)=step.onComplete.partition{it.type in QUEST_ACTION_TYPES};val flags=step.onComplete.filter{it.type==ActionType.SET_FLAG}.mapNotNull{it.key};actions+=step.onComplete.filter{it.type==ActionType.SET_FLAG};state=applyQuestActions(state,id,qa,playerId,currentTick);state=checkBurnoutDeath(state,id,a);val terminal=step.nextStepId==null&&step.nextCondition==null;val fresh=state.active[id]?:active;val next=if(terminal)null else resolveNextStepId(step,fresh,playerFlags+flags,itemHeldProvider);if(next==null&&terminal)state=if(a.returnToGiver)state.markReadyToTurnIn(id)else state.withCompleted(id);else if(next!=null){val target=targetDayForTransition(a,fresh,next);val(bs,qs,cl)=simulateNightOnce(fresh,target);state=state.withActive(entered(fresh.copy(currentStepId=next,progress=0,currentStepStartedAtTick=currentTick,botStats=bs,questStats=qs,chatLog=cl),a.stepById(next)).withVisit(next))};stalled=next==null&&!terminal;actions+=pa;if(next!=null)events+=ActivityEventFactory.stepCompleted(playerId,id,step.id,next,currentTick);if(next==null&&!stalled){if(a.returnToGiver)events+=ActivityEventFactory.readyToTurnIn(playerId,id,a.turnInFacilityId?:a.turnInDialogueId,currentTick)else{rewards+=a.reward;events+=ActivityEventFactory.completed(playerId,a,a.reward,currentTick)}}}else state=state.withActive(active.copy(progress=progress));advanced=!stalled};return ProgressResult(state,events,actions,rewards,advanced)}
fun turnIn(activityId:String,currentState:ActivityState,playerId:String,currentTick:Long=0L):ProgressResult{val active=currentState.findActive(activityId)?:return ProgressResult.noChange(currentState);if(!active.readyToTurnIn)return ProgressResult.noChange(currentState);val a=registry.get(activityId)?:return ProgressResult.noChange(currentState);return ProgressResult(currentState.withCompleted(activityId),listOf(ActivityEventFactory.completed(playerId,a,a.reward,currentTick)),emptyList(),listOf(a.reward),true)}
private fun eventKindOf(e:GameEvent)=when(e){is org.oncraft.event.model.ShipKilledEvent->"ship_killed";is org.oncraft.event.model.WorldEventOccurredEvent->e.eventKind;is org.oncraft.event.model.SystemJumpedEvent->"system_jumped";is org.oncraft.event.model.PlanetLandedEvent->"planet_landed";else->null}
fun matchesTrigger(activity:Activity,event:GameEvent,playerId:String):Boolean=when(activity.source){ActivitySource.PLANET->activity.planetId!=null&&event is org.oncraft.event.model.PlanetLandedEvent&&event.planetId==activity.planetId;ActivitySource.EVENT->if(activity.eventKind==null||eventKindOf(event)!=activity.eventKind)false else if(event is org.oncraft.event.model.ShipKilledEvent)event.shooterId==playerId&&(activity.eventFactionId==null||event.targetFaction==activity.eventFactionId)else true;else->false}
private fun context(a:Activity,active:ActiveActivity,flags:Set<String>,items:((String,String)->Boolean)?,visited:((String)->Boolean)?)=FinaleConditionContext(questStats=active.questStats,stringStats=active.stringStats,playerFlags=flags.filter{it.isNotBlank()}.toSet(),currentStepId=active.currentStepId,questId=a.id,day=active.questStats["day"]?:active.questStats[DAY_KEY]?:0,itemHeldProvider=items,visitedStepsProvider=visited?:{active.visitCount(it)>0})
fun isChoiceAvailable(activity:Activity,active:ActiveActivity,choice:Choice,playerFlags:Set<String> = emptySet(),itemHeldProvider:((String,String)->Boolean)?=null,visitedStepsProvider:((String)->Boolean)?=null):Boolean{val c=choice.condition?:return true;return evaluateFinaleCondition(c,context(activity,active,playerFlags,itemHeldProvider,visitedStepsProvider))}
fun resolveNextStepId(step:Step,active:ActiveActivity,playerFlags:Set<String> = emptySet(),itemHeldProvider:((String,String)->Boolean)?=null):String?{val c=step.nextCondition?:return step.nextStepId;val a=registry.get(active.activityId)?:return null;return if(evaluateFinaleCondition(c,context(a,active,playerFlags,itemHeldProvider,null)))step.nextStepId else step.nextOnFalse}
private fun matchCondition(c:Condition,e:GameEvent,i:ItemChecker,a:ActiveActivity,t:Long,p:String)=when(c.type){ConditionType.TALK_TO->matchTalkTo(c,e);ConditionType.KILL->matchKill(c,e,p);ConditionType.VISIT->matchVisit(c,e);ConditionType.WAIT->matchWait(c,e,a,t);ConditionType.SURVIVE->matchSurvive(c,e,a,t);ConditionType.SCAN->matchScan(c,e);ConditionType.ESCORT->matchEscort(c,e,a,t);ConditionType.DEFEND->matchSurvive(c,e,a,t);ConditionType.DELIVER->matchDeliver(c,e,i);else->false}
private fun conditionHoldsNow(c:Condition,a:ActiveActivity)=when(c.type){ConditionType.STEP_VISITED->c.visitedStepId?.let{c.visitCountMatches(a.visitCount(it))}?:false;ConditionType.CHECK_LOCATION->c.locationId?.let{locationProvider?.invoke(it)?:false}?:false;else->false}
fun isStepConditionMet(activity:Activity,active:ActiveActivity)=activity.stepById(active.currentStepId)?.let{conditionHoldsNow(it.condition,active)}?:false
fun isSyncSatisfied(activity:Activity,active:ActiveActivity,group:GroupActivity?=null,acceptedPlayers:Set<String> = emptySet(),elapsedTicks:Int=0,idlePlayerIds:Set<String> = emptySet()):Boolean{val step=activity.stepById(active.currentStepId)?:return true;if(!step.isSyncPoint||group==null||group.isSolo)return true;val accepted=acceptedPlayers.ifEmpty{group.boards.keys};if(accepted.isEmpty())return true;return step.syncSatisfied(group.arrivalsAt(step.id).count{it in accepted},accepted.size,elapsedTicks,idlePlayerIds)}
private fun matchTalkTo(c:Condition,e:GameEvent):Boolean{if(e !is org.oncraft.event.model.DialogueCompletedEvent)return false;if((c.npcId!=null&&c.npcId!=e.npcId)||(c.dialogueId!=null&&c.dialogueId!=e.dialogueId))return false;if(c.npcRace==null&&c.npcArchetype==null&&c.npcHasHiddenMotive==null)return true;val f=npcFactsProvider?.invoke(e.npcId)?:return false;return(c.npcRace==null||c.npcRace.equals(f.race,true))&&(c.npcArchetype==null||c.npcArchetype.equals(f.archetype,true))&&(c.npcHasHiddenMotive==null||c.npcHasHiddenMotive==f.hasHiddenMotive)}
private fun matchKill(c:Condition,e:GameEvent,p:String)=e is org.oncraft.event.model.ShipKilledEvent&&(c.factionId==null||c.factionId==e.targetFaction)&&(c.targetId==null||c.targetId==e.targetId)&&(!c.requirePlayerKill||e.shooterId==p)
private fun matchVisit(c:Condition,e:GameEvent):Boolean{if(e is org.oncraft.event.model.FacilityEnteredEvent&&((c.facilityId!=null&&c.facilityId==e.facilityId)||(c.planetId!=null&&c.planetId==e.planetId)))return true;val landed=when(e){is org.oncraft.event.model.PlanetLandedEvent->e.planetId;is org.oncraft.event.model.LandingCompletedEvent->e.planetId;else->null};if(c.planetId!=null&&c.planetId==landed)return true;return e is org.oncraft.event.model.SystemJumpedEvent&&c.systemId!=null&&c.systemId==e.toSystemId}
private fun matchWait(c:Condition,e:GameEvent,a:ActiveActivity,t:Long)=e is org.oncraft.event.model.TimeHourPassedEvent&&t-(a.currentStepStartedAtTick?:a.startedAtTick)>=c.ticks.coerceAtLeast(0)
private fun matchScan(c:Condition,e:GameEvent):Boolean{if(e !is org.oncraft.event.model.WorldEventOccurredEvent)return false;val kind=c.eventKind?.let{it==e.eventKind}?:(e.eventKind=="scan_completed"||e.eventKind=="scanner_result");return kind&&(c.systemId==null||c.systemId==e.systemId)&&(c.targetId==null||c.targetId==(e.details["targetId"]?:e.details["npcId"]))}
private fun matchSurvive(c:Condition,e:GameEvent,a:ActiveActivity,t:Long)=matchWait(c,e,a,t)&&(c.locationId?.let{locationProvider?.invoke(it)?:false}?:true)
private fun matchEscort(c:Condition,e:GameEvent,a:ActiveActivity,t:Long)=if(c.systemId!=null||c.planetId!=null||c.facilityId!=null)matchVisit(c,e)else matchSurvive(c,e,a,t)
private fun matchTargetLost(c:Condition,e:GameEvent)=(c.type==ConditionType.ESCORT||c.type==ConditionType.DEFEND)&&c.targetId!=null&&e is org.oncraft.event.model.ShipKilledEvent&&e.targetId==c.targetId
private fun matchDeliver(c:Condition,e:GameEvent,i:ItemChecker):Boolean{if(e !is org.oncraft.event.model.FacilityEnteredEvent||(c.facilityId!=null&&c.facilityId!=e.facilityId))return false;val item=c.itemId?:return false;return i.hasItem(item,c.count.coerceAtLeast(1))}
private fun targetDayForTransition(a:Activity,active:ActiveActivity,next:String):Int{val d=active.questStats[DAY_KEY]?:0;if(d>0)return d;if(!next.contains("_morning"))return 0;return(a.stepById(next)?.day?:0).takeIf{it>1}?:0}
private fun simulateNightOnce(active:ActiveActivity,day:Int):Triple<Map<String,Map<String,Int>>,Map<String,Int>,List<ChatMessage>>{val done=active.questStats[NIGHT_SIMULATED_KEY]?:0;if(day<=0||day<=done)return Triple(active.botStats,active.questStats,active.chatLog);val rng=kotlin.random.Random("${active.activityId}|night|$day".hashCode());val bs=simulateBotNight(active.botStats,rng);val(qs,msgs)=simulateBotActions(active.questStats,day,rng);return Triple(bs,qs+(NIGHT_SIMULATED_KEY to day),(active.chatLog+msgs+chatBotBanter(day,rng)).takeLast(CHAT_LOG_LIMIT))}
private fun applyQuestActions(state:ActivityState,activityId:String,actions:List<Action>,playerId:String,currentTick:Long=0):ActivityState{var s=state;val initial=s.active[activityId]?:return state;val a=registry.get(activityId);val stats=initial.questStats.toMutableMap();var message:String?=null;for(q in actions)when(q.type){ActionType.ADD_QUEST_STAT->{val k=q.key?:continue;if(!reserved(k))stats[k]=((stats[k]?:0)+q.amount.toInt()).coerceAtLeast(0)};ActionType.SET_QUEST_MODE->{val m=q.value?:continue;s=s.withActive(s.active[activityId]?.copy(questMode=m)?:continue)};ActionType.ROLL_QUEST_MODE->{val active=s.active[activityId]?:continue;if(active.questMode==null){val m=if(roll(activityId,active.currentStepId,"mode")<=10)"lies"else"truth";s=s.withActive(active.copy(questMode=m))}};ActionType.STAT_ACTION->{val k=q.statId?:continue;if(!reserved(k)){val r=roll(activityId,s.active[activityId]?.currentStepId,k);val b=when{r<=2->-5;r>=19->25;else->8+(r-2)*10/17};var d=b*q.multiplier;if((stats["is_half_action"]?:0)==1)d/=2;stats[k]=((stats[k]?:15)+d).coerceAtLeast(0)}};ActionType.SET_RESOURCE->{val k=q.resourceId?:continue;if(!reserved(k))stats[k]=q.resourceAmount.coerceIn(0,max(k))};ActionType.ADD_RESOURCE->{val k=q.resourceId?:continue;if(!reserved(k))stats[k]=((stats[k]?:0)+q.resourceAmount).coerceIn(0,max(k))};ActionType.NO_SLEEP->{if(a?.mechanics?.sleepEnabled==false)continue;val stability=stats["stability"]?:15;val nights=stats["no_sleep_nights"]?:0;if(nights>=3){stats["burnout"]=BURNOUT_LETHAL;stats["energy"]=0;stats["can_do_evening"]=0;message="Ночей без сна: $nights. Выгорание критическое."}else{if(stability>=q.threshold){stats["energy"]=30;stats["burnout"]=(stats["burnout"]?:0)+BURNOUT_PER_NIGHT;stats["can_do_evening"]=1;stats["sleep_failed"]=0}else{stats["energy"]=60;stats["can_do_evening"]=0;stats["sleep_failed"]=1};stats["no_sleep_nights"]=nights+1}};ActionType.ADVANCE_DAY->{val d=stats[DAY_KEY]?:0;val target=q.toDay?.coerceAtLeast(1)?:(d+1).coerceAtLeast(1);if(target>d)stats[DAY_KEY]=target};ActionType.ROLL_RANDOM->{val k=q.statId?:continue;if(q.rollMax>=q.rollMin){val span=q.rollMax-q.rollMin+1;val seed="$activityId|${s.active[activityId]?.currentStepId}|${q.rollId?:k}".hashCode().toLong();stats[k]=q.rollMin+(((seed*2654435761L)ushr 1)%span).toInt()}};else->{}};val updated=s.active[activityId]?.let{it.copy(questStats=stats.toMap(),lastMessage=message)}?:return s;return s.withActive(weekly(a,staged(a,updated,currentTick)))}
private fun entered(active:ActiveActivity,step:Step?):ActiveActivity{if(step==null||step.tickStats.isEmpty()||active.visitCount(step.id)>0)return active;val stats=active.questStats.toMutableMap();for(t in step.tickStats)if(t.stat !in SYSTEM_QUEST_STATS&&!reserved(t.stat))stats[t.stat]=((stats[t.stat]?:0)+t.amount).coerceAtLeast(0);return active.copy(questStats=stats)}
private fun weekly(a:Activity?,active:ActiveActivity):ActiveActivity{val keys=a?.weeklyReset?:return active;val day=active.questStats[DAY_KEY]?:return active;if(keys.isEmpty()||day<=1||day%DAYS_PER_WEEK!=0)return active;val stats=active.questStats.toMutableMap();var changed=false;for(k in keys)if(k !in SYSTEM_QUEST_STATS&&!reserved(k)&&stats[k]!=0){stats[k]=0;changed=true};return if(changed)active.copy(questStats=stats)else active}
private fun staged(a:Activity?,active:ActiveActivity,tick:Long):ActiveActivity{val r=a?.stageRules?:return active;if(!r.isEnabled)return active;val next=r.stageAt(((active.questStats[DAY_KEY]?:1)-1).coerceAtLeast(0));return if(next==active.stage)active else active.copy(stage=next,stageChangedAtTick=tick)}
private fun checkBurnoutDeath(state:ActivityState,id:String,a:Activity):ActivityState{val active=state.active[id]?:return state;return if((active.questStats["burnout"]?:0)>100&&a.stepById(active.currentStepId)?.phase!=StepPhase.FINALE)state.withActive(active.copy(readyToTurnIn=false))else state}
private fun roll(id:String,step:String?,salt:String):Int{var h=id.hashCode();h=h*31+(step?.hashCode()?:0);h=h*31+salt.hashCode();return(((h.toLong()*2654435761L)ushr 1).toInt().mod(20))+1}
private fun simulateBotNight(botStats:Map<String,Map<String,Int>>,rng:kotlin.random.Random):Map<String,Map<String,Int>>{val p=listOf("stability","speed","compat");return botStats.mapValues{(_,stats)->val b=stats.toMutableMap();val grow=p.random(rng);b[grow]=(b[grow]?:15)+8;val lose=p.filter{it!=grow}.random(rng);b[lose]=((b[lose]?:15)-4).coerceAtLeast(0);b.toMap()}}
private fun simulateBotActions(stats:Map<String,Int>,day:Int,rng:kotlin.random.Random):Pair<Map<String,Int>,List<ChatMessage>>{val out=stats.toMutableMap();val messages=mutableListOf<ChatMessage>();val ids=listOf("bot_1","bot_2","bot_3");ids.forEach{id->val r=rng.nextInt(100);if(r<12){messages+=Chat.bot(day=day,botId=id,text=listOf("ты опять забыл точку с запятой?","я видел твой коммит. Это было ужасно.","у тебя тесты падают. Я не буду это фиксить.","твой рефакторинг сломал мою ветку. Спасибо.","кто-нибудь объяснит, зачем ты это сделал?","я не сплю. Но и не работаю. Как ты.").random(rng),target=ids.filter{it!=id}.random(rng))}else if(r<25){val help=rng.nextBoolean();val stat=listOf("stability","speed","compat").random(rng);val text=if(help){out[stat]=(out[stat]?:15)+5;"я пушнул фикс в '$stat'. Вроде собралось."}else{out[stat]=((out[stat]?:15)-5).coerceAtLeast(0);"кто-то ковырял '$stat' ночью. Я сделал бэкап."};messages+=Chat.bot(day=day,botId=id,text=text,target=Chat.SENDER_PLAYER)}};return out to messages}
private fun chatBotBanter(day:Int,rng:kotlin.random.Random):List<ChatMessage>{val ids=listOf("bot_1","bot_2","bot_3");if(rng.nextInt(100)>=40)return emptyList();val speaker=ids.random(rng);val out=mutableListOf<ChatMessage>();val sticker=rng.nextInt(100)<35;val text=if(sticker)listOf("[стикер: кот в терминале]","[стикер: утка смотрит на компилятор]","[стикер: робопёс показывает большой палец]","[стикер: тост с джемом в форме бага]","[стикер: человек засыпает на клавиатуре]").random(rng)else listOf("кто-нибудь знает, почему у меня 42 варнинга?","я сделал кофе. Он был холодный. Как и мой код.","видел сегодня коммит в 4 утра. Не мой.","почему в логе опять пишет кто-то без имени?","я почти закончил. Осталось только всё переделать.","мур1 опять спит. Мур1, ты здесь?").random(rng);out+=Chat.bot(day=day,botId=speaker,text=text,target=if(sticker)null else ids.filter{it!=speaker}.random(rng));if(rng.nextInt(100)<30){val responder=ids.filter{it!=speaker}.random(rng);out+=Chat.bot(day=day,botId=responder,text=listOf("не я. И это официально.","я тоже это видел. Молчал.","записал. Потом посмотрю, что записал.","[стикер: робопёс делает вид, что не при делах]").random(rng),target=speaker)};return out}
private fun generateBotReactionToAction(
    choiceId: String,
    day: Int,
    rng: kotlin.random.Random,
): List<ChatMessage> {
    fun msg(id: String, text: String) = Chat.bot(
        day = day,
        botId = id,
        text = text,
        target = Chat.SENDER_PLAYER,
    )
    return when {
        choiceId.contains("collect_speed") ->
            listOf(msg("bot_1", "опять гонишься за скоростью? Не забудь про кэш."))
        choiceId.contains("collect_stability") ->
            listOf(msg("bot_2", "стабильность — это хорошо. Меньше крашей."))
        choiceId.contains("collect_compat") ->
            listOf(msg("bot_3", "совместимость? Главное, чтобы мой код не сломало."))
        choiceId.contains("nosleep") ->
            listOf(msg("bot_1", "ты не спишь? Я тоже. Кофе уже не помогает."))
        choiceId.contains("sleep_early") ->
            listOf(msg("bot_2", "спокойной ночи. Я ещё поковыряюсь."))
        choiceId.contains("lie") ->
            listOf(msg("bot_3", "хм. Ты что-то скрываешь? Ладно, не моё дело."))
        rng.nextInt(100) < 30 ->
            listOf(msg("bot_${rng.nextInt(1, 4)}", "у меня компилятор опять память жрёт. Кто-нибудь спит?"))
        else -> listOf(
            msg(
                "bot_${rng.nextInt(1, 4)}",
                listOf(
                    "принял. Записал. Не спрашивай куда.",
                    "видел. Молчу. Но видел.",
                    "ок. Двигаемся дальше.",
                    "это было решение. Я не говорю, что хорошее.",
                    "[стикер: робопёс делает пометку в блокноте]",
                ).random(rng),
            )
        )
    }
}
}
