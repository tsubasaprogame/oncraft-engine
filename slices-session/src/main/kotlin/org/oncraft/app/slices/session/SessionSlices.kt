package org.oncraft.app.slices.session
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.oncraft.app.combat.ModuleWeaponResolver
import org.oncraft.app.ship.*
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.source.FileSystemMapSource
import org.oncraft.app.slices.core.*
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.domain.DomainSlices
import org.oncraft.app.slices.player.PlayerSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.app.system.*
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.core.errors.Result
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.app.slices.session.activity.*
import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.app.slices.session.location.LocationTransitionService
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.event.model.EventListener
import org.oncraft.market.engine.MarketEngine
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.*
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.model.ReputationThresholds
import org.oncraft.ship.model.ShipInstance
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.*
data class SessionSlices(val instanceRegistry:InstanceRegistry,val systemSpawner:SystemSpawner,val moduleWeaponResolver:ModuleWeaponResolver,val playerEngine:PlayerEngine,val playerShipRef:ShipInstance,val playerShipId:String,val dialogueActionApplier:PlayerDialogueActionApplier,val sessionCache:SessionCacheStore,val sessionLoader:(String)->FlightSession?,val locationTransitions:LocationTransitionService,val interactions:InteractionSession,val aggregateTicker:AggregateTicker,val lodManager:org.oncraft.world.engine.LodManager?=null,val autoSaveCoordinator:org.oncraft.replay.save.AutoSaveCoordinator,val runtimeFactory:SystemRuntimeFactory,val activitySlices:ActivitySlices,val quests:QuestSession,val marketSlices:MarketSlices,val reputationEngine:ReputationEngine,val lootRoller:LootRoller,val socialOrchestrator:SocialSessionOrchestrator,val reputationAdapter:ReputationEngineAdapter?=null,val reputationDecay:org.oncraft.reputation.engine.ReputationDecay?=null,val remoteActions:RemoteActionApplier?=null):AutoCloseable{
companion object{
private fun createNewPlayer(playerId:String="local_player")=PlayerState.Active(playerId=playerId,name="Ranger",credits=1000L,inventory=org.oncraft.inventory.model.Inventory.EMPTY,reputation=emptyMap(),ship=null,version=0L,locale="en",missionLog=org.oncraft.player.model.MissionLog.EMPTY,brokenRefs=emptyList(),activities=org.oncraft.activity.model.ActivityState.EMPTY)
fun load(config:AppConfig,core:CoreSlices,content:ContentSlices,registry:RegistrySlices,domain:DomainSlices,player:PlayerSlices,savedInstances:List<PersistentInstance> = emptyList()):SessionSlices{
val localPlayerId=domain.multiplayerEngine.localPlayerId
val initialPlayer=when(val r=runBlocking{content.playerSource.load()}){is Result.Success->r.value;is Result.Failure->createNewPlayer(localPlayerId)}
val normalizedPlayer=normalizePlayerModules(initialPlayer as PlayerState.Active,registry.module)
val playerEngine=player.playerFactory(localPlayerId,normalizedPlayer)
val instanceRegistry=InstanceRegistry().apply{if(savedInstances.isNotEmpty())load(savedInstances)}
val activityEngine=ActivityEngine(registry.activity,registry.statConfigs,domain.galaxyEngine::matchesLocation)
val itemChecker=PlayerItemChecker(playerEngine);val commandLog=org.oncraft.replay.log.CommandLog()
val activitySlices=ActivitySlices(activityEngine,registry.activity,playerEngine,core.eventBus,localPlayerId,itemChecker,registry.statConfigs,commandLog)
val quests=QuestSessionImpl(activitySlices,activityEngine,registry.activity,playerEngine,localPlayerId,itemChecker)
CoroutineScope(SupervisorJob()+Dispatchers.Default).launch{activitySlices.migrateQuestStats()}
core.eventBus.subscribe(EventListener{activitySlices.enqueue(it)})
val reputationEngine=ReputationEngine();val lootRoller=LootRoller()
core.eventBus.subscribe("loot.picked_up"){if(it is org.oncraft.event.model.LootPickedUpEvent)runBlocking{it.items.forEach{item->playerEngine.addItem(item.templateId,item.count,activitySlices.currentTick)}}}
val moduleWearApplier=ModuleWearApplier(playerEngine,core.eventBus,commandLog)
core.eventBus.subscribe("modules.worn"){if(it is org.oncraft.event.model.ModulesWorn)runBlocking{moduleWearApplier.apply(it)}}
val autoSaveService=org.oncraft.replay.save.AutoSaveService(config.saveDir)
val autoSaveCoordinator=org.oncraft.replay.save.AutoSaveCoordinator(org.oncraft.replay.save.AutoSaveTrigger(),org.oncraft.replay.save.SessionSnapshotter(autoSaveService),autoSaveService,commandLog,config.gameSeed)
val sessionCache=SessionCacheStore()
val marketSlices=MarketSlices(registry.market,MarketEngine,playerEngine,core.eventBus){sessionCache.currentSystemId()}
val playerShipRef=normalizedPlayer.activeShip?:run{val starter=createStarterShip(registry.template,registry.module,registry.hull);val updated=normalizePlayerModules(normalizedPlayer.withShip(starter),registry.module);runBlocking{playerEngine.restore(updated, 0L)};updated.activeShip?:starter}
val playerShipId=playerShipRef.id
val systemSpawner=SystemSpawner(registry.blueprint,domain.blueprintSpawner,instanceRegistry,registry.hull,registry.module,registry.template,eventBus=core.eventBus)
val moduleDurability=playerModuleDurability(playerEngine)
val moduleWeaponResolver=ModuleWeaponResolver(registry.module,{id->((runBlocking{playerEngine.current()}as? Result.Success)?.value as? PlayerState.Active)?.inventory?.find(id)?.templateId},moduleDurability)
val dialogueActionApplier=player.dialogueActionApplierFactory(playerEngine)
val systemsDir=config.systemsDir
val sessionLoader:(String)->FlightSession?={systemId->sessionCache.get(systemId)?:run{when(val r=FileSystemMapSource(systemsDir).load(systemId)){is Result.Success->{val initial=SystemSession.start(r.value,playerShipRef,eventBus=core.eventBus);val seed=config.gameSeed.xor(systemId.hashCode().toLong());val has=instanceRegistry.all().any{inst->(inst.location is InstanceLocation.InSystem&&(inst.location as InstanceLocation.InSystem).systemId==systemId)||(inst.location is InstanceLocation.InHangar&&(inst.location as InstanceLocation.InHangar).hangar.systemId==systemId)};if(!has)systemSpawner.populateHangars(r.value,initial.state.tick,seed,config.npcPerHangar);val populated=systemSpawner.populate(r.value,playerShipId,initial.state,seed);val session=SystemSession(r.value,playerShipId,populated,initial.time,instanceRegistry,eventBus=core.eventBus,reputationResolver=ReputationResolver(registry.faction),lootRoller=lootRoller,blueprintRegistry=registry.blueprint,commandLog=commandLog,systemSpawner=systemSpawner,moduleDurability=moduleDurability,npcMarketFor={facilityId->marketSlices.marketSnapshot(facilityId)});session.weaponResolver=moduleWeaponResolver;session.aiProfileResolver={it?.let{registry.faction.get(it)?.aiProfile}?.let{registry.aiProfile.get(it)}};session.isHostile={a,b->resolveHostility(registry,playerEngine,a,b)};session.npcShipFactory={inst,coords->systemSpawner.rebuildShip(inst,coords,kotlin.random.Random(seed.xor(inst.instanceId.hashCode().toLong())))};sessionCache.put(systemId,session);session};is Result.Failure->null}}}
val transitionMutex=Mutex();val locationTransitions=LocationTransitionService(domain.galaxyEngine,transitionMutex,sessionLoader)
val interactions=InteractionSession(domain.dialogueEngine,activitySlices,dialogueActionApplier,playerEngine,domain.galaxyEngine,registry.activity,localPlayerId,transitionMutex)
val reputationAdapter=ReputationEngineAdapter(reputationEngine,core.eventBus,instanceRegistry,{sessionCache.get(it)?.state},{id,delta->playerEngine.adjustReputation(id,delta);Unit},localPlayerId)
val socialOrchestrator=SocialSessionOrchestrator(playerEngine,core.eventBus)
val lodManager=org.oncraft.world.engine.LodManager(instanceRegistry)
val galaxyLazy=lazy{runBlocking{content.galaxySource.load()}.let{if(it is Result.Success)it.value else null}}
val aggregateTicker=WorldAggregateTicker({instanceRegistry},{galaxyLazy.value},{sessionCache.currentSystemId()},{lodManager})
return SessionSlices(instanceRegistry,systemSpawner,moduleWeaponResolver,playerEngine,playerShipRef,playerShipId,dialogueActionApplier,sessionCache,sessionLoader,locationTransitions,interactions,aggregateTicker,lodManager,autoSaveCoordinator,SystemRuntimeFactory.ROUND_TRIP_NOOP,activitySlices,quests,marketSlices,reputationEngine,lootRoller,socialOrchestrator,reputationAdapter,org.oncraft.reputation.engine.ReputationDecay())
}}

/**
 * Самый свежий тик загруженных систем. Пока системы нет — тик квестов.
 *
 * Нужен UI и мосту: события, рождённые действием игрока вне доменного
 * `tick()`, должны нести игровое время, а не wall clock.
 */
fun currentTick():Long=sessionCache.all().maxOfOrNull{it.gameTime.tick}?:activitySlices.currentTick

/**
 * Сетевой статус сессии для интерфейса.
 *
 * Возвращает [org.oncraft.multiplayer.model.CoopStatus.SOLO], когда кооп не подключён:
 * панель не должна знать, есть ли транспорт, - она просто читает статус.
 */
fun coopStatus():org.oncraft.multiplayer.model.CoopStatus=if(remoteActions==null)org.oncraft.multiplayer.model.CoopStatus.SOLO else org.oncraft.multiplayer.model.CoopStatus(connected=true,localPlayerId=playerEngine.playerId)
fun dematerializeSystem(systemId:String):Int{val manager=lodManager?:return 0;val session=sessionCache.get(systemId)?:return 0;val sys=session as? SystemSession?:return 0;return manager.dematerialize(systemId,sys.state)}
fun tickReputationDecay(currentHour:Long):Int{val decay=reputationDecay?:return 0;if(currentHour<=decay.lastDecayHour)return 0;var changed=0;for((id,value)in playerEngine.reputationSnapshot()){val next=decay.tick(value,currentHour);if(next!=value){playerEngine.setReputation(id,next);changed++}};decay.markProcessed(currentHour);return changed}
override fun close(){reputationAdapter?.close();activitySlices.close()}}
internal fun playerModuleDurability(playerEngine:PlayerEngine):(String)->Int?={id->((runBlocking{playerEngine.current()}as? Result.Success)?.value as? PlayerState.Active)?.inventory?.find(id)?.durability}
internal fun resolveHostility(registry:RegistrySlices,playerEngine:PlayerEngine,a:String?,b:String?):Boolean{if(a==null||b==null||a==b)return false;val content=registry.faction.isHostile(a,b);val other=when{a=="player"->b;b=="player"->a;else->null};if(other==null)return content;return ReputationThresholds.isHostile(playerEngine.reputationWith(other)?:0)}
