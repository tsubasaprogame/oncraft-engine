import type { Commodity, EquipmentModule, GameState, MarketOffer, SpaceTarget, WeaponState } from '../types'
import type { RenderBody, RenderJumpPoint, RenderSnapshot } from './renderContract'

const clamp = (value: number, minimum: number, maximum: number) => Math.min(maximum, Math.max(minimum, value))
const distance = (ax: number, ay: number, bx: number, by: number) => Math.hypot(ax - bx, ay - by)

export const displayId = (id: string) => id
  .split(/[_-]+/)
  .filter(Boolean)
  .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
  .join(' ') || id

const systemNames: Record<string, string> = { sol: 'Сол', vega: 'Вега', alpha_centauri: 'Альфа Центавра' }
const bodyNames: Record<string, string> = { earth: 'Земля', moon: 'Луна' }
const systemName = (id: string) => systemNames[id] ?? displayId(id)
const bodyName = (body: RenderBody) => bodyNames[body.id] ?? displayId(body.id)

const commodityCategory = (id: string): Commodity['category'] => {
  if (id === 'food' || id === 'water') return 'food'
  if (id === 'medicine' || id === 'luxury_goods') return 'luxury'
  if (id.includes('contraband') || id.includes('restricted')) return 'restricted'
  return 'industrial'
}

const moduleSlot = (id: string): EquipmentModule['slot'] => {
  if (id.includes('scanner') || id.includes('locator')) return 'scanner'
  if (id.includes('engine')) return 'engine'
  return 'weapon'
}

const targetBase = (id: string, systemId: string, x: number, y: number) => ({
  id,
  systemId,
  maxHull: 0,
  routeDays: 1,
  fuelCost: 0,
  scanDefense: 0,
  modules: [] as string[],
  cargo: [] as string[],
  hostile: false,
  inRadar: true,
  worldX: x,
  worldY: y,
})

export function snapshotToGameState(snapshot: RenderSnapshot, previous: GameState): GameState {
  const player = snapshot.ships.find((ship) => ship.player)
  if (!player) return { ...previous, runtime: 'live', notice: 'Снимок игры не содержит корабль игрока' }

  const rawTargets: SpaceTarget[] = [
    ...snapshot.bodies.map((body): SpaceTarget => ({
      ...targetBase(body.id, snapshot.systemId, body.position.x, body.position.y),
      targetType: body.kind === 'STATION' ? 'station' : 'planet',
      name: bodyName(body),
      kind: body.kind === 'STATION' ? 'Станция' : body.kind === 'MOON' ? 'Луна' : 'Планета',
      faction: 'Астрономический объект',
      distance: distance(player.position.x, player.position.y, body.position.x, body.position.y),
      x: 50,
      y: 50,
      canLand: snapshot.location.landableTargetIds?.includes(body.id) ?? false,
    })),
    ...snapshot.ships.filter((ship) => !ship.player).map((ship): SpaceTarget => ({
      ...targetBase(ship.id, snapshot.systemId, ship.position.x, ship.position.y),
      targetType: 'ship',
      maxHull: ship.maxHullHp,
      name: displayId(ship.modelId),
      kind: 'Корабль',
      faction: 'Контакт',
      distance: distance(player.position.x, player.position.y, ship.position.x, ship.position.y),
      x: 50,
      y: 50,
    })),
    ...(snapshot.jumpPoints ?? []).map((jump: RenderJumpPoint): SpaceTarget => ({
      ...targetBase(jump.id, snapshot.systemId, jump.position.x, jump.position.y),
      targetType: 'jump',
      destinationSystem: jump.targetSystemId,
      name: systemName(jump.targetSystemId),
      kind: 'Точка перехода',
      faction: 'Направленный маршрут',
      distance: distance(player.position.x, player.position.y, jump.position.x, jump.position.y),
      x: 50,
      y: 50,
      canJump: distance(player.position.x, player.position.y, jump.position.x, jump.position.y) <= jump.radius,
    })),
  ]

  const extent = Math.max(1200, ...rawTargets.flatMap((target) => [
    Math.abs((target.worldX ?? 0) - player.position.x),
    Math.abs((target.worldY ?? 0) - player.position.y),
  ])) * 1.15
  const targets = rawTargets.map((target) => ({
    ...target,
    x: clamp(50 + ((target.worldX ?? 0) - player.position.x) / extent * 42, 6, 94),
    y: clamp(50 - ((target.worldY ?? 0) - player.position.y) / extent * 42, 8, 92),
  }))
  const selectedTargetId = targets.some((target) => target.id === previous.selectedTargetId)
    ? previous.selectedTargetId
    : targets.some((target) => target.id === snapshot.combat?.sharedTargetId)
      ? snapshot.combat?.sharedTargetId ?? null
      : targets[0]?.id ?? null
  const targetHull = Object.fromEntries(snapshot.ships.filter((ship) => !ship.player).map((ship) => [ship.id, ship.hullHp]))
  const weaponTargets = new Map(snapshot.combat?.weaponTargets?.map((target) => [target.slotIndex, target.targetId]) ?? [])
  const weapons: WeaponState[] = (player.weapons ?? []).map((weapon) => ({
    slotIndex: weapon.slotIndex,
    moduleId: weapon.moduleId,
    name: displayId(weapon.moduleId),
    damage: weapon.damage,
    range: weapon.range,
    initiative: weapon.initiative,
    damageType: weapon.damageType.toUpperCase() === 'EXPLOSIVE' ? 'explosive' : 'energy',
    targetId: weaponTargets.get(weapon.slotIndex) ?? null,
  }))
  const modules: EquipmentModule[] = (player.modules ?? []).map((module) => ({
    id: module.moduleId,
    name: displayId(module.moduleId),
    slot: moduleSlot(module.moduleId),
    price: 0,
    stock: 0,
    condition: module.broken ? 0 : 100,
    stats: { 'Распределение энергии': module.energyAllocation },
    slotIndex: module.slotIndex,
    enabled: module.enabled,
    energyAllocation: module.energyAllocation,
  }))
  const offers: MarketOffer[] = snapshot.interaction?.market?.offers.map((offer) => ({
    id: offer.templateId,
    kind: offer.kind,
    price: offer.price,
    owned: offer.ownedCount,
    stock: offer.stock ?? Number.MAX_SAFE_INTEGER,
    sellPrice: offer.sellPrice,
    canBuy: offer.canBuy,
  })) ?? []
  const commodities: Commodity[] = offers.filter((offer) => offer.kind === 'ITEM').map((offer) => ({
    id: offer.id,
    name: displayId(offer.id),
    category: commodityCategory(offer.id),
    price: offer.price,
    sellPrice: offer.sellPrice,
    stock: offer.stock,
    owned: offer.owned,
    trend: 0,
    legal: true,
  }))
  const autopilot = player.autopilotTarget
  const routeTarget = autopilot
    ? targets.find((target) => distance(target.worldX ?? 0, target.worldY ?? 0, autopilot.x, autopilot.y) <= 1)
    : undefined
  const route = routeTarget ? {
    targetId: routeTarget.id,
    destinationSystem: routeTarget.destinationSystem ?? null,
    daysRemaining: routeTarget.canLand || routeTarget.canJump ? 0 : 1,
    fuelCost: 0,
    awaitingJump: Boolean(routeTarget.canJump),
    external: true,
  } : null
  const currentFacilityId = snapshot.location.facilityId ?? null
  const locationName = snapshot.location.facilities?.find((facility) => facility.id === currentFacilityId)?.name
    ?? (snapshot.location.planetId ? displayId(snapshot.location.planetId) : systemName(snapshot.systemId))

  return {
    ...previous,
    runtime: 'live',
    screen: snapshot.location.kind === 'SPACE' ? 'space' : 'planet',
    planetMode: currentFacilityId && previous.planetMode === 'port' ? 'market' : previous.planetMode,
    systemId: snapshot.systemId,
    locationName,
    shipName: displayId(player.modelId),
    playerX: 50,
    playerY: 50,
    targets,
    selectedTargetId,
    route,
    turn: snapshot.combat?.turnNumber ?? snapshot.tick,
    credits: snapshot.interaction?.credits ?? previous.credits,
    player: snapshot.interaction?.player
      ? {
        id: snapshot.interaction.player.playerId,
        name: snapshot.interaction.player.name,
        reputation: snapshot.interaction.player.reputation,
      }
      : null,
    hull: player.maxHullHp > 0 ? Math.round(player.hullHp / player.maxHullHp * 100) : 0,
    damageReduction: player.shieldReductionPercent ?? 0,
    shipSpeed: Math.round(player.speed),
    weapons,
    targetHull,
    modules,
    cargoModules: [],
    installedModules: Object.fromEntries((player.modules ?? []).map((module) => [`slot-${module.slotIndex}`, module.moduleId])),
    commodities,
    currentFacilityId,
    pendingLandingTargetId: snapshot.location.pendingLanding?.targetId ?? null,
    facilities: snapshot.location.facilities ?? [],
    marketOffers: offers,
    inventory: snapshot.interaction?.inventory?.map((item) => ({
      templateId: item.templateId,
      name: displayId(item.templateId),
      count: item.count,
    })) ?? [],
    tradePartners: snapshot.interaction?.tradePartners?.map((partner) => ({
      id: partner.playerId,
      name: partner.name,
      reputation: partner.reputation,
    })) ?? [],
    inCombat: Boolean(snapshot.combat),
  }
}
