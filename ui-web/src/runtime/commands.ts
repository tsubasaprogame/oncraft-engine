import type { GameAction, GameState } from '../types'
import type { RenderCommand, RenderCommandKind } from './renderContract'

export interface RuntimeActionPlan {
  applyLocally: boolean
  commands: RenderCommand[]
  notice?: string
}

type CommandDetails = Partial<Omit<RenderCommand, 'schemaVersion' | 'type' | 'commandId' | 'kind'>>
export type CommandIdFactory = () => string

const local = (): RuntimeActionPlan => ({ applyLocally: true, commands: [] })
const rejected = (notice: string): RuntimeActionPlan => ({ applyLocally: false, commands: [], notice })

export function commandsForAction(action: GameAction, state: GameState, idFactory: CommandIdFactory): RuntimeActionPlan {
  const command = (kind: RenderCommandKind, details: CommandDetails = {}): RenderCommand => ({
    schemaVersion: 1,
    type: 'COMMAND',
    commandId: idFactory(),
    kind,
    ...details,
  })
  const selectedTarget = state.targets.find((target) => target.systemId === state.systemId && target.id === state.selectedTargetId)
  const combatStart = (targetId: string) => state.inCombat ? [] : [command('START_COMBAT', { targetId })]

  switch (action.type) {
    case 'target/select':
    case 'overlay/close':
    case 'notice':
      return local()
    case 'overlay/open':
      if (['map', 'ship', 'quests', 'inventory', 'news', 'search', 'settings'].includes(action.overlay)) return local()
      if (['communication', 'scan', 'prices', 'pilotTrade', 'market', 'dialogue', 'help'].includes(action.overlay)) {
        return rejected('Эта демонстрационная панель не подключена к текущему игровому контракту')
      }
      return local()
    case 'route/set': {
      const target = state.targets.find((candidate) => candidate.systemId === state.systemId && candidate.id === action.targetId)
      if (!target || !Number.isFinite(target.worldX) || !Number.isFinite(target.worldY)) return rejected('Игровые координаты цели недоступны')
      return { applyLocally: false, commands: [command('SET_AUTOPILOT', { x: Math.round(target.worldX!), y: Math.round(target.worldY!) })] }
    }
    case 'route/clear':
      return rejected('Отмена автопилота пока не поддержана контрактом render-api v1')
    case 'turn/end':
      return { applyLocally: false, commands: [command('START_TURN')] }
    case 'jump/perform': {
      if (selectedTarget?.targetType !== 'jump' || !selectedTarget.destinationSystem) return rejected('Выберите точку перехода текущей системы')
      return { applyLocally: false, commands: [command('HYPERJUMP', { targetId: selectedTarget.destinationSystem })] }
    }
    case 'screen/land': {
      if (state.pendingLandingTargetId) {
        return { applyLocally: false, commands: [command('COMPLETE_LANDING', { targetId: state.pendingLandingTargetId })] }
      }
      if (!selectedTarget || (selectedTarget.targetType !== 'planet' && selectedTarget.targetType !== 'station')) return rejected('Выберите планету или станцию для посадки')
      return { applyLocally: false, commands: [command('REQUEST_LANDING', { targetId: selectedTarget.id })] }
    }
    case 'screen/takeoff': {
      const commands = state.currentFacilityId
        ? [command('LEAVE_FACILITY'), command('TAKEOFF')]
        : [command('TAKEOFF')]
      return { applyLocally: false, commands }
    }
    case 'planet/mode': {
      const commands: RenderCommand[] = []
      if (action.mode === 'port' && state.currentFacilityId) commands.push(command('LEAVE_FACILITY'))
      if ((action.mode === 'market' || action.mode === 'equipment') && !state.currentFacilityId) {
        const market = state.facilities?.find((facility) => facility.kind === 'MARKET')
        if (!market) return rejected('На этой планете нет доступного рынка')
        commands.push(command('ENTER_FACILITY', { targetId: market.id }))
      }
      return { applyLocally: true, commands }
    }
    case 'facility/enter':
      return { applyLocally: false, commands: [command('ENTER_FACILITY', { targetId: action.facilityId })] }
    case 'facility/leave':
      return state.currentFacilityId
        ? { applyLocally: false, commands: [command('LEAVE_FACILITY')] }
        : rejected('Корабль не находится в заведении')
    case 'weapon/assign':
      if (!state.weapons.some((weapon) => weapon.slotIndex === action.slotIndex && weapon.moduleId)) return rejected('Выбранный оружейный слот пуст')
      return {
        applyLocally: false,
        commands: [...combatStart(action.targetId), command('SET_WEAPON_TARGET', { slotIndex: action.slotIndex, targetId: action.targetId })],
      }
    case 'weapon/assignAll': {
      const commands = state.weapons
        .filter((weapon) => weapon.moduleId && (!action.onlyUnassigned || !weapon.targetId))
        .map((weapon) => command('SET_WEAPON_TARGET', { slotIndex: weapon.slotIndex, targetId: action.targetId }))
      if (!commands.length) return rejected('Нет оружия для назначения на цель')
      return { applyLocally: false, commands: [...combatStart(action.targetId), ...commands] }
    }
    case 'weapon/clear':
      return { applyLocally: false, commands: [command('CLEAR_WEAPON_TARGET', { slotIndex: action.slotIndex })] }
    case 'weapon/clearAll':
      return { applyLocally: false, commands: state.weapons.map((weapon) => command('CLEAR_WEAPON_TARGET', { slotIndex: weapon.slotIndex })) }
    case 'module/buy':
    case 'trade/buy':
    case 'trade/sell': {
      const buy = action.type !== 'trade/sell'
      const targetId = action.type === 'module/buy' ? action.moduleId : action.commodityId
      const quantity = action.type === 'module/buy' ? 1 : action.quantity
      if (!Number.isSafeInteger(quantity) || quantity < 1) return rejected('Укажите целое количество больше нуля')
      return { applyLocally: false, commands: [command(buy ? 'BUY_MARKET_ITEM' : 'SELL_MARKET_ITEM', { targetId, quantity })] }
    }
    case 'inventory/transfer':
      if (!Number.isSafeInteger(action.quantity) || action.quantity < 1) return rejected('Укажите целое количество больше нуля')
      return {
        applyLocally: false,
        commands: [command('TRANSFER_ITEM', { targetId: action.recipientId, choiceId: action.templateId, quantity: action.quantity })],
      }
    case 'module/install':
      return rejected('Установка модулей пока не поддержана контрактом render-api v1')
  }
}
