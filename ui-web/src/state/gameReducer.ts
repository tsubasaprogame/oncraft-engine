import { targetInSystem } from '../data/demo'
import type { GameAction, GameState } from '../types'
import { combatTargetError, CROSS_SYSTEM_REASON, DESTROYED_REASON, EMPTY_SLOT_REASON, isCombatTarget, isTargetDestroyed } from './combat'
import { modulePurchaseError } from './equipment'
import { applyTrade } from './trade'
import { resolveTurn } from './turn'

const CURRENT_SYSTEM_JUMP_REASON = 'Прыжок в текущую систему недоступен'
const LANDING_REASON = 'Посадка недоступна: завершите маршрут к планете в текущей системе'

const slotTypeById: Record<string, 'weapon' | 'scanner' | 'engine'> = {
  'weapon-1': 'weapon', 'weapon-2': 'weapon', 'weapon-3': 'weapon', 'weapon-4': 'weapon', 'weapon-5': 'weapon',
  scanner: 'scanner', engine: 'engine',
}

export function gameReducer(state: GameState, action: GameAction): GameState {
  switch (action.type) {
    case 'target/select': {
      if (action.targetId === null) return { ...state, selectedTargetId: null }
      const target = targetInSystem(state.systemId, action.targetId, state.targets)
      if (!target) return { ...state, notice: CROSS_SYSTEM_REASON }
      if (isCombatTarget(target) && isTargetDestroyed(state, target.id)) return { ...state, notice: DESTROYED_REASON }
      return { ...state, selectedTargetId: action.targetId }
    }
    case 'route/set': {
      if (action.targetId === 'jump-vega' && state.systemId === 'vega') return { ...state, notice: CURRENT_SYSTEM_JUMP_REASON }
      const target = targetInSystem(state.systemId, action.targetId, state.targets)
      if (!target) return { ...state, notice: CROSS_SYSTEM_REASON }
      if (isCombatTarget(target) && isTargetDestroyed(state, target.id)) return { ...state, notice: DESTROYED_REASON }
      if (state.fuel < target.fuelCost) return { ...state, notice: `Недостаточно топлива: требуется ${target.fuelCost}, доступно ${state.fuel}` }
      return {
        ...state,
        selectedTargetId: target.id,
        route: {
          targetId: target.id,
          destinationSystem: target.destinationSystem ?? null,
          daysRemaining: target.routeDays,
          fuelCost: target.fuelCost,
          awaitingJump: false,
        },
        notice: `Маршрут: ${target.name} · ${target.routeDays} ход.`,
      }
    }
    case 'route/clear': return { ...state, route: null, notice: 'Маршрут отменён' }
    case 'turn/end': return resolveTurn(state)
    case 'jump/perform': {
      if (state.route?.destinationSystem === state.systemId) return { ...state, notice: CURRENT_SYSTEM_JUMP_REASON }
      if (!state.route?.awaitingJump || !state.route.destinationSystem) return state
      if (state.fuel < state.route.fuelCost) return { ...state, notice: `Недостаточно топлива: требуется ${state.route.fuelCost}, доступно ${state.fuel}` }
      return {
        ...state,
        systemId: state.route.destinationSystem,
        fuel: state.fuel - state.route.fuelCost,
        route: null,
        selectedTargetId: null,
        weapons: state.weapons.map((weapon) => ({ ...weapon, targetId: null })),
        notice: 'Прыжок выполнен · прибытие через точку Вега',
      }
    }
    case 'screen/land': {
      const target = targetInSystem(state.systemId, state.selectedTargetId, state.targets)
      if (!target) return { ...state, notice: CROSS_SYSTEM_REASON }
      if (target.targetType !== 'planet') return { ...state, notice: 'Посадка доступна только на планету' }
      if (state.route?.targetId !== target.id || state.route.daysRemaining !== 0 || state.route.destinationSystem !== null) {
        return { ...state, notice: LANDING_REASON }
      }
      return { ...state, screen: 'planet', planetMode: 'port', overlay: null, route: null }
    }
    case 'screen/takeoff': return { ...state, screen: 'space', overlay: null }
    case 'planet/mode': return { ...state, planetMode: action.mode, overlay: null, notice: null }
    case 'overlay/open': return { ...state, overlay: action.overlay }
    case 'overlay/close': return { ...state, overlay: null }
    case 'weapon/assign': {
      const weapon = state.weapons.find((item) => item.slotIndex === action.slotIndex)
      if (!weapon?.moduleId) return { ...state, notice: EMPTY_SLOT_REASON }
      const target = targetInSystem(state.systemId, action.targetId, state.targets)
      const error = combatTargetError(state, target)
      if (error) return { ...state, notice: error }
      return { ...state, weapons: state.weapons.map((item) => item.slotIndex === action.slotIndex ? { ...item, targetId: action.targetId } : item) }
    }
    case 'weapon/clear':
      return { ...state, weapons: state.weapons.map((weapon) => weapon.slotIndex === action.slotIndex ? { ...weapon, targetId: null } : weapon) }
    case 'weapon/assignAll': {
      const target = targetInSystem(state.systemId, action.targetId, state.targets)
      const error = combatTargetError(state, target)
      if (error) return { ...state, notice: error }
      return { ...state, weapons: state.weapons.map((weapon) => weapon.moduleId && (!action.onlyUnassigned || !weapon.targetId) ? { ...weapon, targetId: action.targetId } : weapon) }
    }
    case 'weapon/clearAll':
      return { ...state, weapons: state.weapons.map((weapon) => ({ ...weapon, targetId: null })) }
    case 'module/buy': {
      const error = modulePurchaseError(state, action.moduleId)
      if (error) return { ...state, notice: error }
      const module = state.modules.find((item) => item.id === action.moduleId)!
      return {
        ...state,
        credits: state.credits - module.price,
        cargoModules: [...state.cargoModules, module.id],
        modules: state.modules.map((item) => item.id === module.id ? { ...item, stock: item.stock - 1 } : item),
        notice: `${module.name} перемещён в трюм`,
      }
    }
    case 'module/install': {
      const ownedIndex = state.cargoModules.indexOf(action.moduleId)
      const module = state.modules.find((item) => item.id === action.moduleId)
      if (ownedIndex < 0 || !module || slotTypeById[action.slotId] !== module.slot) return { ...state, notice: 'Модуль несовместим с выбранным слотом' }
      const previous = state.installedModules[action.slotId]
      const cargo = [...state.cargoModules]
      cargo.splice(ownedIndex, 1)
      if (previous) cargo.push(previous)
      const weaponSlot = action.slotId.startsWith('weapon-') ? Number(action.slotId.slice('weapon-'.length)) - 1 : null
      return {
        ...state,
        cargoModules: cargo,
        installedModules: { ...state.installedModules, [action.slotId]: action.moduleId },
        scannerPower: module.slot === 'scanner' ? module.stats.Мощность : state.scannerPower,
        shipSpeed: module.slot === 'engine' ? module.stats.Скорость : state.shipSpeed,
        weapons: module.slot === 'weapon' && weaponSlot !== null
          ? state.weapons.map((weapon) => weapon.slotIndex === weaponSlot ? {
              ...weapon,
              moduleId: module.id,
              name: module.name,
              damage: module.stats.Урон,
              range: module.stats.Дальность,
              initiative: module.stats.Инициатива,
              damageType: module.damageType ?? weapon.damageType,
              targetId: null,
            } : weapon)
          : state.weapons,
        notice: `${module.name} установлен`,
      }
    }
    case 'trade/buy': return applyTrade(state, 'buy', action.commodityId, action.quantity)
    case 'trade/sell': return applyTrade(state, 'sell', action.commodityId, action.quantity)
    case 'notice': return { ...state, notice: action.message }
    default: return state
  }
}
