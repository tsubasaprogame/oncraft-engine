export type ScreenId = 'space' | 'planet'
export type SystemId = string
export type TargetId = string
export type OverlayId = 'map' | 'ship' | 'communication' | 'scan' | 'prices' | 'pilotTrade' | 'quests' | 'market' | 'dialogue' | 'help' | 'inventory' | 'news' | 'search' | 'settings' | 'player' | null
export type PlanetMode = 'port' | 'equipment' | 'market' | 'ship'
export type DamageType = 'energy' | 'explosive'
export type TargetType = 'planet' | 'station' | 'ship' | 'jump'

export interface SpaceTarget {
  id: TargetId
  systemId: SystemId
  targetType: TargetType
  destinationSystem?: SystemId
  maxHull: number
  name: string
  kind: string
  faction: string
  distance: number
  routeDays: number
  fuelCost: number
  scanDefense: number
  modules: string[]
  cargo: string[]
  x: number
  y: number
  worldX?: number
  worldY?: number
  canLand?: boolean
  canJump?: boolean
  hostile: boolean
  inRadar: boolean
}

export interface WeaponState {
  slotIndex: number
  moduleId: string | null
  name: string
  damage: number
  range: number
  initiative: number
  damageType: DamageType
  targetId: TargetId | null
}

export interface RouteState {
  targetId: TargetId
  destinationSystem: SystemId | null
  daysRemaining: number
  fuelCost: number
  awaitingJump: boolean
  external?: boolean
}

export interface EquipmentModule {
  id: string
  name: string
  slot: 'weapon' | 'scanner' | 'engine'
  damageType?: DamageType
  price: number
  stock: number
  condition: number
  stats: Record<string, number>
  slotIndex?: number
  enabled?: boolean
  energyAllocation?: number
}

export interface Commodity {
  id: string
  name: string
  category: 'food' | 'industrial' | 'luxury' | 'restricted'
  price: number
  sellPrice: number
  stock: number
  owned: number
  trend: number
  legal: boolean
}

export interface MarketOffer {
  id: string
  kind: string
  price: number
  owned: number
  stock: number
  sellPrice: number
  canBuy: boolean
}

export interface FacilityState {
  id: string
  name: string
  kind: string
}

export interface PlayerProfile {
  id: string
  name: string
  reputation: Record<string, number>
}

export interface InventoryItem {
  templateId: string
  name: string
  count: number
}

export interface GameState {
  screen: ScreenId
  planetMode: PlanetMode
  overlay: OverlayId
  player?: PlayerProfile | null
  systemId: SystemId
  targets: SpaceTarget[]
  selectedTargetId: TargetId | null
  route: RouteState | null
  turn: number
  credits: number
  fuel: number
  hull: number
  damageReduction: number
  cargoCapacity: number
  scannerPower: number
  shipSpeed: number
  weapons: WeaponState[]
  targetHull: Record<string, number>
  modules: EquipmentModule[]
  cargoModules: string[]
  installedModules: Record<string, string>
  commodities: Commodity[]
  notice: string | null
  runtime?: 'live'
  shipName?: string
  locationName?: string
  playerX?: number
  playerY?: number
  currentFacilityId?: string | null
  pendingLandingTargetId?: string | null
  facilities?: FacilityState[]
  marketOffers?: MarketOffer[]
  inventory?: InventoryItem[]
  tradePartners?: PlayerProfile[]
  inCombat?: boolean
}

export type GameAction =
  | { type: 'target/select'; targetId: TargetId | null }
  | { type: 'route/set'; targetId: TargetId }
  | { type: 'route/clear' }
  | { type: 'turn/end' }
  | { type: 'jump/perform' }
  | { type: 'screen/land' }
  | { type: 'screen/takeoff' }
  | { type: 'planet/mode'; mode: PlanetMode }
  | { type: 'facility/enter'; facilityId: string }
  | { type: 'facility/leave' }
  | { type: 'overlay/open'; overlay: Exclude<OverlayId, null> }
  | { type: 'overlay/close' }
  | { type: 'weapon/assign'; slotIndex: number; targetId: TargetId }
  | { type: 'weapon/clear'; slotIndex: number }
  | { type: 'weapon/assignAll'; targetId: TargetId; onlyUnassigned: boolean }
  | { type: 'weapon/clearAll' }
  | { type: 'module/buy'; moduleId: string }
  | { type: 'module/install'; moduleId: string; slotId: string }
  | { type: 'trade/buy'; commodityId: string; quantity: number }
  | { type: 'trade/sell'; commodityId: string; quantity: number }
  | { type: 'inventory/transfer'; recipientId: string; templateId: string; quantity: number }
  | { type: 'notice'; message: string }

export type Dispatch = (action: GameAction) => void
