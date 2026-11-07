export type RenderCommandKind =
  | 'START_TURN'
  | 'SET_AUTOPILOT'
  | 'HYPERJUMP'
  | 'START_COMBAT'
  | 'SET_WEAPON_TARGET'
  | 'CLEAR_WEAPON_TARGET'
  | 'REQUEST_LANDING'
  | 'COMPLETE_LANDING'
  | 'TAKEOFF'
  | 'ENTER_FACILITY'
  | 'LEAVE_FACILITY'
  | 'BUY_MARKET_ITEM'
  | 'SELL_MARKET_ITEM'
  | 'TRANSFER_ITEM'

export interface RenderCommand {
  schemaVersion: 1
  type: 'COMMAND'
  commandId: string
  kind: RenderCommandKind
  x?: number
  y?: number
  slotIndex?: number
  targetId?: string
  choiceId?: string
  quantity?: number
}

export interface RenderPoint { x: number; y: number }
export interface RenderWeapon {
  slotIndex: number
  moduleId: string
  damage: number
  range: number
  initiative: number
  damageType: string
}
export interface RenderShip {
  id: string
  player: boolean
  position: RenderPoint
  heading: number
  speed: number
  hullHp: number
  maxHullHp: number
  modelId: string
  weapons?: RenderWeapon[]
  modules?: Array<{ slotIndex: number; moduleId: string; enabled: boolean; energyAllocation: number; broken?: boolean }>
  shieldReductionPercent?: number
  autopilotTarget?: RenderPoint | null
}
export interface RenderBody {
  id: string
  kind: 'PLANET' | 'MOON' | 'STATION'
  position: RenderPoint
  radius: number
  modelId: string
}
export interface RenderJumpPoint {
  id: string
  targetSystemId: string
  position: RenderPoint
  radius: number
}
export interface RenderMarketOffer {
  templateId: string
  kind: string
  price: number
  ownedCount: number
  canBuy: boolean
  stock: number | null
  sellPrice: number
  sellableInstanceIds?: string[]
}
export interface RenderSnapshot {
  schemaVersion: number
  type: 'SNAPSHOT'
  sequence: number
  tick: number
  systemId: string
  ships: RenderShip[]
  bodies: RenderBody[]
  jumpPoints?: RenderJumpPoint[]
  combat?: {
    turnNumber: number
    sharedTargetId: string | null
    weaponTargets?: Array<{ slotIndex: number; targetId: string }>
  } | null
  location: {
    kind: 'SPACE' | 'PLANET' | 'FACILITY'
    systemId?: string
    planetId?: string | null
    facilityId?: string | null
    facilities?: Array<{ id: string; name: string; kind: string }>
    landableTargetIds?: string[]
    pendingLanding?: { targetId: string; requestTick: number } | null
  }
  interaction?: {
    credits: number
    player?: {
      playerId: string
      name: string
      reputation: Record<string, number>
    } | null
    market?: { offers: RenderMarketOffer[] } | null
    inventory?: Array<{ templateId: string; count: number }>
    tradePartners?: Array<{
      playerId: string
      name: string
      reputation: Record<string, number>
    }>
  } | null
}
export interface CommandAck {
  type: 'COMMAND_ACK'
  commandId: string
  accepted: boolean
  code?: string | null
  message?: string | null
}
export interface RenderProtocolError {
  type: 'PROTOCOL_ERROR'
  code: string
  message: string
}
export type RenderServerMessage = RenderSnapshot | CommandAck | RenderProtocolError
export type RuntimeStatus = 'demo' | 'connecting' | 'connected' | 'disconnected' | 'error'
export type RuntimeServerEvent =
  | { channel: 'status'; status: 'connecting' | 'connected' | 'disconnected' | 'error'; message?: string }
  | { channel: 'render'; message: RenderServerMessage }
