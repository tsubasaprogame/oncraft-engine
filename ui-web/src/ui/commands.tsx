import type { ReactNode } from 'react'
import {
  BookOpen,
  Check,
  Crosshair,
  Map,
  Maximize2,
  MessageCircle,
  Navigation,
  PackageOpen,
  Rocket,
  ScanLine,
  Ship,
  Store,
  Wrench,
  X,
} from 'lucide-react'
import { initialGameState, targetInSystem } from '../data/demo'
import { CROSS_SYSTEM_REASON, DESTROYED_REASON, EMPTY_SLOT_REASON, NON_COMBAT_REASON, isCombatTarget } from '../state/combat'
import type { TradeSide } from '../state/trade'
import type { Dispatch, GameState, PlanetMode } from '../types'
import type { CommandBinding, CommandBindingKind } from './schema'

export interface MarketSelection {
  commodityId: string | null
  side: TradeSide
  quantity: number
  maxQuantity: number
  unavailableReason: string | null
  category?: string
}

export interface EquipmentSelection {
  moduleId: string | null
  unavailableReason: string | null
  visibleModuleIds?: readonly string[]
  category?: string
}

export interface LoadoutSelection {
  slotId: string
  moduleId: string | null
  unavailableReason: string | null
  compatibleModuleIds?: readonly string[]
}

export interface SpaceContextSelection {
  targetId: string
  confirmingRoute: boolean
}

export interface CommandLocalHandlers {
  selectCommodity?: (id: string, side: TradeSide) => void
  selectCategory?: (category: string) => void
  selectModule?: (id: string) => void
  selectSlot?: (id: string) => void
  selectFacility?: (id: string) => void
  selectSide?: (side: TradeSide) => void
  setQuantity?: (quantity: number) => void
  confirm?: () => void
  cancel?: () => void
  primary?: () => void
  getMarketSelection?: () => MarketSelection | null
  getMarketCategory?: () => string
  getEquipmentSelection?: () => EquipmentSelection | null
  getLoadoutSelection?: () => LoadoutSelection | null
  getSpaceContextSelection?: () => SpaceContextSelection | null
  getPlanetSelection?: () => { facility: string } | null
}

export interface CommandContext {
  state: GameState
  dispatch: Dispatch
  weaponsOpen: boolean
  setWeaponsOpen: (open: boolean) => void
  setActiveSlot: (slot: number) => void
  activeSlot?: number
  closeOverlay: () => void
  local: CommandLocalHandlers
}

export interface CommandDefinition {
  id: string
  label: string
  description: string
  icon: ReactNode
  hotkey?: string
  labelFor?: (context: CommandContext, binding?: CommandBinding) => string
  compatiblePanels: readonly string[]
  minWidth: number
  minHeight: number
  isEnabled: (context: CommandContext, binding?: CommandBinding) => boolean
  unavailableReason: (context: CommandContext, binding?: CommandBinding) => string | null
  execute: (context: CommandContext, binding?: CommandBinding) => void
}

export const requiredCommandIds = [
  'space.map', 'space.autopilot', 'space.weapons', 'space.weaponSlot', 'space.weaponAssignAll', 'space.weaponAssignUnassigned',
  'space.weaponClear', 'space.weaponClearAll', 'space.communication', 'space.scan', 'space.endTurn',
  'space.route', 'space.routeConfirm', 'space.routeCancel', 'space.prices', 'space.land', 'space.jump',
  'planet.mode', 'planet.facility', 'planet.takeoff', 'planet.primary', 'planet.diagnostics', 'planet.dialogue', 'planet.archive', 'planet.cityRoute',
  'equipment.selectCategory', 'equipment.selectModule', 'equipment.buy', 'equipment.openLoadout',
  'loadout.selectSlot', 'loadout.selectModule', 'loadout.install',
  'market.selectCategory', 'market.selectCommodity', 'market.selectSide', 'market.quantity', 'market.quantitySlider', 'market.max', 'market.confirm',
  'overlay.close', 'overlay.confirm', 'overlay.cancel',
] as const

export type CommandId = typeof requiredCommandIds[number]
export type DynamicCommandId =
  | 'space.weaponSlot'
  | 'planet.mode'
  | 'planet.facility'
  | 'equipment.selectCategory'
  | 'equipment.selectModule'
  | 'loadout.selectSlot'
  | 'loadout.selectModule'
  | 'market.selectCategory'
  | 'market.selectCommodity'
  | 'market.selectSide'

export interface CommandBindingRegistration {
  definitionId: DynamicCommandId
  binding: CommandBinding
}

export const planetModeBindings = ['port', 'equipment', 'market', 'ship'] as const satisfies readonly PlanetMode[]
export const facilityBindings = ['spaceport', 'bar', 'archive'] as const
export const loadoutSlotBindings = ['weapon-1', 'weapon-2', 'weapon-3', 'weapon-4', 'weapon-5', 'scanner', 'engine'] as const
export const marketCategoryBindings = ['all', 'food', 'industrial', 'luxury', 'restricted'] as const
export const equipmentCategoryBindings = ['all', 'weapon', 'scanner', 'engine'] as const
export const tradeSideBindings = ['buy', 'sell'] as const satisfies readonly TradeSide[]

const bindingsFor = (
  definitionId: DynamicCommandId,
  kind: CommandBindingKind,
  ids: readonly (string | number)[],
): CommandBindingRegistration[] => ids.map((id) => ({ definitionId, binding: { kind, id: String(id) } }))

/** The dynamic allowlist comes from current game/command definitions, not layout instances. */
export const bindingRegistry: readonly CommandBindingRegistration[] = [
  ...bindingsFor('market.selectCommodity', 'commodity', initialGameState.commodities.map(({ id }) => id)),
  ...bindingsFor('equipment.selectCategory', 'category', equipmentCategoryBindings),
  ...bindingsFor('equipment.selectModule', 'module', initialGameState.modules.map(({ id }) => id)),
  ...bindingsFor('space.weaponSlot', 'slot', initialGameState.weapons.map(({ slotIndex }) => slotIndex)),
  ...bindingsFor('loadout.selectSlot', 'slot', loadoutSlotBindings),
  ...bindingsFor('loadout.selectModule', 'module', initialGameState.modules.map(({ id }) => id)),
  ...bindingsFor('planet.mode', 'planetMode', planetModeBindings),
  ...bindingsFor('planet.facility', 'facility', facilityBindings),
  ...bindingsFor('market.selectCategory', 'category', marketCategoryBindings),
  ...bindingsFor('market.selectSide', 'marketSide', tradeSideBindings),
]

const alwaysEnabled = () => true
const noUnavailableReason = () => null
const hasBinding = <Kind extends CommandBindingKind>(
  binding: CommandBinding | undefined,
  kind: Kind,
): binding is CommandBinding & { kind: Kind } => binding?.kind === kind && binding.id.length > 0
const canonicalBindingKeys = new Set(bindingRegistry.map(({ definitionId, binding }) => (
  `${definitionId}:${binding.kind}:${binding.id}`
)))
const hasCanonicalBinding = <Kind extends CommandBindingKind>(
  definitionId: DynamicCommandId,
  binding: CommandBinding | undefined,
  kind: Kind,
): binding is CommandBinding & { kind: Kind } => (
  hasBinding(binding, kind) && canonicalBindingKeys.has(`${definitionId}:${binding.kind}:${binding.id}`)
)
const bindingReason = (
  definitionId: DynamicCommandId,
  binding: CommandBinding | undefined,
  kind: CommandBindingKind,
): string | null => hasCanonicalBinding(definitionId, binding, kind) ? null : 'Неизвестная привязка кнопки'
const dynamicEnabled = (definitionId: DynamicCommandId, kind: CommandBindingKind) => (
  _context: CommandContext,
  binding?: CommandBinding,
) => hasCanonicalBinding(definitionId, binding, kind)
const dynamicReason = (definitionId: DynamicCommandId, kind: CommandBindingKind) => (
  _context: CommandContext,
  binding?: CommandBinding,
) => bindingReason(definitionId, binding, kind)

const selectedTarget = (context: CommandContext) => targetInSystem(context.state.systemId, context.state.selectedTargetId, context.state.targets)
const selectedPilot = (context: CommandContext) => {
  const target = selectedTarget(context)
  return target?.targetType === 'ship' && (context.state.targetHull[target.id] ?? target.maxHull) > 0 ? target : null
}

const marketSelection = (context: CommandContext) => context.local.getMarketSelection?.() ?? null
const equipmentSelection = (context: CommandContext) => context.local.getEquipmentSelection?.() ?? null
const loadoutSelection = (context: CommandContext) => context.local.getLoadoutSelection?.() ?? null
const noMarketSelectionReason = 'Выберите товар и сторону сделки, чтобы рассчитать ордер.'
const noLoadoutSelectionReason = 'В трюме нет совместимых модулей для выбранного слота'
const planetModeLabels: Readonly<Record<string, string>> = { port: 'Космопорт', equipment: 'Оборудование', market: 'Товарный рынок', ship: 'Корабль' }
const facilityLabels: Readonly<Record<string, string>> = { spaceport: 'Космопорт', bar: 'Бар', archive: 'Архив' }
const equipmentCategoryLabels: Readonly<Record<string, string>> = { all: 'Все модули', weapon: 'Оружие', scanner: 'Сканеры', engine: 'Двигатели' }
const marketCategoryLabels: Readonly<Record<string, string>> = { all: 'Все товары', food: 'Продовольствие', industrial: 'Промышленность', luxury: 'Предметы роскоши', restricted: 'Ограниченные' }
const slotLabels: Readonly<Record<string, string>> = { 'weapon-1': 'Оружие 1', 'weapon-2': 'Оружие 2', 'weapon-3': 'Оружие 3', 'weapon-4': 'Оружие 4', 'weapon-5': 'Оружие 5', scanner: 'Сканер', engine: 'Двигатель' }
const bindingLabel = (labels: Readonly<Record<string, string>>, fallback: string) => (
  _context: CommandContext,
  binding?: CommandBinding,
) => binding ? labels[binding.id] ?? fallback : fallback
const moduleLabel = (context: CommandContext, binding?: CommandBinding) => (
  context.state.modules.find((module) => module.id === binding?.id)?.name ?? 'Выбрать модуль'
)
const commodityLabel = (context: CommandContext, binding?: CommandBinding) => (
  context.state.commodities.find((commodity) => commodity.id === binding?.id)?.name ?? 'Выбрать товар'
)
const weaponTargetReason = (context: CommandContext): string | null => {
  if (!context.state.selectedTargetId) return 'Выберите цель, чтобы назначить оружие'
  const target = selectedTarget(context)
  if (!target) return CROSS_SYSTEM_REASON
  if (!isCombatTarget(target)) return NON_COMBAT_REASON
  return (context.state.targetHull[target.id] ?? target.maxHull) <= 0 ? DESTROYED_REASON : null
}

const overlayPanels = ['overlay.map', 'overlay.communication', 'overlay.scan', 'overlay.prices', 'overlay.pilotTrade'] as const

export const commandRegistry: Readonly<Record<CommandId, CommandDefinition>> = {
  'space.map': {
    id: 'space.map', label: 'Карта M', description: 'Открыть галактическую карту', icon: <Map size={14} />, hotkey: 'M',
    compatiblePanels: ['space.hud'], minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'overlay/open', overlay: 'map' }),
  },
  'space.autopilot': {
    id: 'space.autopilot', label: 'Автопилот', description: 'Построить маршрут к выбранному объекту', icon: <Navigation size={14} />,
    compatiblePanels: ['space.hud'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => Boolean(selectedTarget(context)),
    unavailableReason: (context) => selectedTarget(context) ? null : 'Выберите объект текущей системы для автопилота',
    execute: (context) => {
      const target = selectedTarget(context)
      if (target) context.dispatch({ type: 'route/set', targetId: target.id })
    },
  },
  'space.weapons': {
    id: 'space.weapons', label: 'Оружие W', description: 'Показать или скрыть оружейные слоты', icon: <Crosshair size={14} />, hotkey: 'W',
    compatiblePanels: ['space.hud', 'space.screen', 'space.weaponToggle'], minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ weaponsOpen, setWeaponsOpen }) => setWeaponsOpen(!weaponsOpen),
  },
  'space.weaponSlot': {
    id: 'space.weaponSlot', label: 'Слот оружия', description: 'Выбрать оружейный слот', icon: <Crosshair size={14} />,
    compatiblePanels: ['space.screen', 'space.weapons'], minWidth: 2, minHeight: 1,
    labelFor: (context, binding) => {
      const weapon = context.state.weapons.find(({ slotIndex }) => String(slotIndex) === binding?.id)
      if (!weapon) return 'Слот оружия'
      const target = targetInSystem(context.state.systemId, weapon.targetId, context.state.targets)
      const destroyed = target && (context.state.targetHull[target.id] ?? target.maxHull) <= 0
      const outOfRange = Boolean(target && !destroyed && target.distance > weapon.range)
      const targetLabel = destroyed ? 'уничтожена' : target?.name ?? 'не назначена'
      return `Слот ${weapon.slotIndex + 1} ${weapon.name} · Урон ${weapon.damage} · Дальность ${weapon.range} км · Инициатива ${weapon.initiative} · Тип: ${weapon.damageType === 'energy' ? 'Энергетический' : 'Взрывной'} · Цель: ${targetLabel}${outOfRange ? ' · Вне дальности' : ''}`
    },
    isEnabled: dynamicEnabled('space.weaponSlot', 'slot'), unavailableReason: dynamicReason('space.weaponSlot', 'slot'),
    execute: (context, binding) => {
      if (!hasCanonicalBinding('space.weaponSlot', binding, 'slot')) return
      const slotIndex = Number(binding.id)
      const weapon = context.state.weapons.find(({ slotIndex: candidate }) => candidate === slotIndex)
      if (!weapon || !Number.isInteger(slotIndex)) return
      context.setActiveSlot(slotIndex)
      context.setWeaponsOpen(true)
      if (!weapon.moduleId) context.dispatch({ type: 'notice', message: EMPTY_SLOT_REASON })
    },
  },
  'space.weaponAssignAll': {
    id: 'space.weaponAssignAll', label: 'Все на цель', description: 'Назначить все оружейные слоты на выбранную цель', icon: <Crosshair size={14} />,
    compatiblePanels: ['space.weapons'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => !weaponTargetReason(context), unavailableReason: weaponTargetReason,
    execute: ({ state, dispatch }) => {
      if (state.selectedTargetId) dispatch({ type: 'weapon/assignAll', targetId: state.selectedTargetId, onlyUnassigned: false })
    },
  },
  'space.weaponAssignUnassigned': {
    id: 'space.weaponAssignUnassigned', label: 'Неназначенные', description: 'Назначить свободные оружейные слоты на выбранную цель', icon: <Crosshair size={14} />,
    compatiblePanels: ['space.weapons'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => !weaponTargetReason(context), unavailableReason: weaponTargetReason,
    execute: ({ state, dispatch }) => {
      if (state.selectedTargetId) dispatch({ type: 'weapon/assignAll', targetId: state.selectedTargetId, onlyUnassigned: true })
    },
  },
  'space.weaponClear': {
    id: 'space.weaponClear', label: 'Снять', description: 'Снять цель с активного оружейного слота', icon: <X size={14} />,
    compatiblePanels: ['space.weapons'], minWidth: 2, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: (context) => context.dispatch({ type: 'weapon/clear', slotIndex: context.activeSlot ?? 0 }),
  },
  'space.weaponClearAll': {
    id: 'space.weaponClearAll', label: 'Снять все', description: 'Снять цели со всех оружейных слотов', icon: <X size={14} />,
    compatiblePanels: ['space.weapons'], minWidth: 2, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'weapon/clearAll' }),
  },
  'space.communication': {
    id: 'space.communication', label: 'Связь T', description: 'Открыть канал связи с выбранным кораблём', icon: <MessageCircle size={14} />, hotkey: 'T',
    compatiblePanels: ['space.hud', 'space.context'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => Boolean(selectedPilot(context)),
    unavailableReason: (context) => selectedPilot(context) ? null : 'Выберите корабль для связи',
    execute: ({ dispatch }) => dispatch({ type: 'overlay/open', overlay: 'communication' }),
  },
  'space.scan': {
    id: 'space.scan', label: 'Сканер I', description: 'Сканировать выбранный объект', icon: <ScanLine size={14} />, hotkey: 'I',
    compatiblePanels: ['space.hud', 'space.context'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => Boolean(selectedTarget(context)),
    unavailableReason: (context) => selectedTarget(context) ? null : 'Выберите объект для сканирования',
    execute: ({ dispatch }) => dispatch({ type: 'overlay/open', overlay: 'scan' }),
  },
  'space.endTurn': {
    id: 'space.endTurn', label: 'Завершить ход Space', description: 'Завершить текущий ход', icon: <Navigation size={17} />, hotkey: 'Space',
    compatiblePanels: ['space.hud'], minWidth: 4, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'turn/end' }),
  },
  'space.route': {
    id: 'space.route', label: 'Маршрут', description: 'Построить, заменить или отменить маршрут', icon: <Navigation size={16} />,
    compatiblePanels: ['space.context'], minWidth: 3, minHeight: 1,
    labelFor: (context) => {
      const target = selectedTarget(context)
      if (context.state.route?.targetId === target?.id) return 'Отменить маршрут'
      return context.state.route ? 'Заменить маршрут' : 'Маршрут'
    },
    isEnabled: (context) => Boolean(selectedTarget(context)),
    unavailableReason: (context) => selectedTarget(context) ? null : 'Выберите объект текущей системы для маршрута',
    execute: ({ local }) => local.primary?.(),
  },
  'space.routeConfirm': {
    id: 'space.routeConfirm', label: 'Подтвердить замену', description: 'Подтвердить замену текущего маршрута', icon: <Check size={16} />,
    compatiblePanels: ['space.context'], minWidth: 4, minHeight: 1,
    isEnabled: ({ local }) => Boolean(local.getSpaceContextSelection?.()?.confirmingRoute),
    unavailableReason: ({ local }) => local.getSpaceContextSelection?.()?.confirmingRoute ? null : 'Замена маршрута не ожидает подтверждения',
    execute: ({ local }) => local.confirm?.(),
  },
  'space.routeCancel': {
    id: 'space.routeCancel', label: 'Оставить маршрут', description: 'Оставить текущий маршрут без замены', icon: <X size={16} />,
    compatiblePanels: ['space.context'], minWidth: 4, minHeight: 1,
    isEnabled: ({ local }) => Boolean(local.getSpaceContextSelection?.()?.confirmingRoute),
    unavailableReason: ({ local }) => local.getSpaceContextSelection?.()?.confirmingRoute ? null : 'Замена маршрута не ожидает подтверждения',
    execute: ({ local }) => local.cancel?.(),
  },
  'space.prices': {
    id: 'space.prices', label: 'Цены', description: 'Открыть цены выбранной планеты или станции', icon: <Store size={16} />,
    compatiblePanels: ['space.context'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => {
      const target = selectedTarget(context)
      return target?.targetType === 'planet' || target?.targetType === 'station'
    },
    unavailableReason: (context) => {
      const target = selectedTarget(context)
      return target?.targetType === 'planet' || target?.targetType === 'station' ? null : 'Выберите планету или станцию для просмотра цен'
    },
    execute: ({ dispatch }) => dispatch({ type: 'overlay/open', overlay: 'prices' }),
  },
  'space.land': {
    id: 'space.land', label: 'Сесть', description: 'Посадиться на выбранную планету после прибытия', icon: <Rocket size={16} />,
    compatiblePanels: ['space.context'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => {
      const target = selectedTarget(context)
      if (context.state.runtime === 'live') {
        return Boolean(target && (target.targetType === 'planet' || target.targetType === 'station')
          && (target.canLand || context.state.pendingLandingTargetId === target.id))
      }
      return target?.targetType === 'planet' && context.state.route?.targetId === target.id && context.state.route.daysRemaining === 0
    },
    unavailableReason: () => 'Для посадки завершите маршрут к этой цели',
    execute: ({ dispatch }) => dispatch({ type: 'screen/land' }),
  },
  'space.jump': {
    id: 'space.jump', label: 'Прыжок', description: 'Выполнить переход после прибытия к точке', icon: <Rocket size={16} />,
    compatiblePanels: ['space.context'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => {
      const target = selectedTarget(context)
      if (context.state.runtime === 'live') return Boolean(target?.canJump)
      return target?.targetType === 'jump' && context.state.route?.targetId === target.id
        && context.state.route.daysRemaining === 0 && context.state.route.awaitingJump
    },
    unavailableReason: () => 'Для прыжка завершите маршрут к этой точке перехода',
    execute: ({ dispatch }) => dispatch({ type: 'jump/perform' }),
  },
  'planet.mode': {
    id: 'planet.mode', label: 'Раздел планеты', description: 'Переключить раздел планетарного интерфейса', icon: <Store size={16} />,
    compatiblePanels: ['planet.screen'], minWidth: 3, minHeight: 1,
    labelFor: bindingLabel(planetModeLabels, 'Раздел планеты'),
    isEnabled: dynamicEnabled('planet.mode', 'planetMode'), unavailableReason: dynamicReason('planet.mode', 'planetMode'),
    execute: ({ dispatch }, binding) => {
      if (hasCanonicalBinding('planet.mode', binding, 'planetMode')) {
        dispatch({ type: 'planet/mode', mode: binding.id as PlanetMode })
      }
    },
  },
  'planet.facility': {
    id: 'planet.facility', label: 'Место на планете', description: 'Выбрать место в столичном секторе', icon: <BookOpen size={16} />,
    compatiblePanels: ['planet.screen'], minWidth: 4, minHeight: 1,
    labelFor: bindingLabel(facilityLabels, 'Место на планете'),
    isEnabled: dynamicEnabled('planet.facility', 'facility'), unavailableReason: dynamicReason('planet.facility', 'facility'),
    execute: ({ local }, binding) => {
      if (hasCanonicalBinding('planet.facility', binding, 'facility')) local.selectFacility?.(binding.id)
    },
  },
  'planet.takeoff': {
    id: 'planet.takeoff', label: 'Взлететь', description: 'Вернуться на орбиту', icon: <Rocket size={17} />,
    compatiblePanels: ['planet.screen'], minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'screen/takeoff' }),
  },
  'planet.primary': {
    id: 'planet.primary', label: 'Основное действие', description: 'Выполнить действие выбранного места', icon: <Ship size={17} />,
    compatiblePanels: ['planet.screen'], minWidth: 4, minHeight: 1,
    labelFor: ({ local }) => local.getPlanetSelection?.()?.facility === 'spaceport' ? 'Корабль и ангар' : 'Начать разговор',
    isEnabled: ({ local }) => Boolean(local.primary),
    unavailableReason: ({ local }) => local.primary ? null : 'Выберите место на планете',
    execute: ({ local }) => local.primary?.(),
  },
  'planet.diagnostics': {
    id: 'planet.diagnostics', label: 'Диагностика', description: 'Проверить состояние модулей корабля', icon: <Wrench size={16} />,
    compatiblePanels: ['planet.screen'], minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'notice', message: 'Диагностика завершена · повреждений модулей нет' }),
  },
  'planet.dialogue': {
    id: 'planet.dialogue', label: 'Открыть диалог', description: 'Открыть диалог с собеседником', icon: <MessageCircle size={16} />,
    compatiblePanels: ['planet.screen'], minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'overlay/open', overlay: 'dialogue' }),
  },
  'planet.archive': {
    id: 'planet.archive', label: 'Дела Архива', description: 'Открыть дела Главного Архива', icon: <BookOpen size={16} />,
    compatiblePanels: ['planet.screen'], minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'overlay/open', overlay: 'quests' }),
  },
  'planet.cityRoute': {
    id: 'planet.cityRoute', label: 'Показать цель', description: 'Построить маршрут к Главному Архиву', icon: <Navigation size={15} />,
    compatiblePanels: ['planet.screen'], minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch, local }) => {
      local.selectFacility?.('archive')
      dispatch({ type: 'notice', message: 'Маршрут по городу построен · Главный Архив' })
    },
  },
  'equipment.selectCategory': {
    id: 'equipment.selectCategory', label: 'Фильтр оборудования', description: 'Отфильтровать модули по типу слота', icon: <Wrench size={16} />,
    compatiblePanels: ['equipment.shop'], minWidth: 3, minHeight: 1,
    labelFor: bindingLabel(equipmentCategoryLabels, 'Фильтр оборудования'),
    isEnabled: dynamicEnabled('equipment.selectCategory', 'category'), unavailableReason: dynamicReason('equipment.selectCategory', 'category'),
    execute: ({ local }, binding) => {
      if (hasCanonicalBinding('equipment.selectCategory', binding, 'category')) local.selectCategory?.(binding.id)
    },
  },
  'equipment.selectModule': {
    id: 'equipment.selectModule', label: 'Выбрать модуль', description: 'Выбрать модуль в каталоге оборудования', icon: <Wrench size={16} />,
    compatiblePanels: ['equipment.shop'], minWidth: 3, minHeight: 3,
    labelFor: moduleLabel,
    isEnabled: dynamicEnabled('equipment.selectModule', 'module'), unavailableReason: dynamicReason('equipment.selectModule', 'module'),
    execute: ({ local }, binding) => {
      if (hasCanonicalBinding('equipment.selectModule', binding, 'module')) local.selectModule?.(binding.id)
    },
  },
  'equipment.buy': {
    id: 'equipment.buy', label: 'Купить в трюм', description: 'Купить выбранный модуль и поместить его в трюм', icon: <PackageOpen size={17} />,
    compatiblePanels: ['equipment.shop'], minWidth: 4, minHeight: 1,
    isEnabled: (context) => {
      const selection = equipmentSelection(context)
      return Boolean(selection?.moduleId && !selection.unavailableReason)
    },
    unavailableReason: (context) => {
      const selection = equipmentSelection(context)
      return selection?.unavailableReason ?? (selection?.moduleId ? null : 'В этой категории нет модулей для продажи')
    },
    execute: ({ local }) => local.confirm?.(),
  },
  'equipment.openLoadout': {
    id: 'equipment.openLoadout', label: 'Корабль / трюм', description: 'Открыть комплектацию корабля', icon: <Ship size={17} />,
    compatiblePanels: ['equipment.shop'], minWidth: 4, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ dispatch }) => dispatch({ type: 'planet/mode', mode: 'ship' }),
  },
  'loadout.selectSlot': {
    id: 'loadout.selectSlot', label: 'Выбрать слот', description: 'Выбрать слот комплектации корабля', icon: <Wrench size={16} />,
    compatiblePanels: ['loadout.ship'], minWidth: 3, minHeight: 1,
    labelFor: bindingLabel(slotLabels, 'Выбрать слот'),
    isEnabled: dynamicEnabled('loadout.selectSlot', 'slot'), unavailableReason: dynamicReason('loadout.selectSlot', 'slot'),
    execute: ({ local }, binding) => {
      if (hasCanonicalBinding('loadout.selectSlot', binding, 'slot')) local.selectSlot?.(binding.id)
    },
  },
  'loadout.selectModule': {
    id: 'loadout.selectModule', label: 'Выбрать модуль из трюма', description: 'Выбрать совместимый модуль для установки', icon: <PackageOpen size={16} />,
    compatiblePanels: ['loadout.ship'], minWidth: 4, minHeight: 1,
    labelFor: moduleLabel,
    isEnabled: dynamicEnabled('loadout.selectModule', 'module'), unavailableReason: dynamicReason('loadout.selectModule', 'module'),
    execute: ({ local }, binding) => {
      if (hasCanonicalBinding('loadout.selectModule', binding, 'module')) local.selectModule?.(binding.id)
    },
  },
  'loadout.install': {
    id: 'loadout.install', label: 'Установить', description: 'Установить выбранный модуль из трюма', icon: <Wrench size={17} />,
    compatiblePanels: ['loadout.ship'], minWidth: 4, minHeight: 1,
    isEnabled: (context) => {
      const selection = loadoutSelection(context)
      return Boolean(selection?.moduleId && !selection.unavailableReason)
    },
    unavailableReason: (context) => loadoutSelection(context)?.unavailableReason ?? noLoadoutSelectionReason,
    execute: ({ local }) => local.confirm?.(),
  },
  'market.selectCategory': {
    id: 'market.selectCategory', label: 'Категория товаров', description: 'Отфильтровать товары по категории', icon: <Store size={16} />,
    compatiblePanels: ['market.commodities', 'overlay.pilotTrade'], minWidth: 3, minHeight: 1,
    labelFor: bindingLabel(marketCategoryLabels, 'Категория товаров'),
    isEnabled: dynamicEnabled('market.selectCategory', 'category'), unavailableReason: dynamicReason('market.selectCategory', 'category'),
    execute: ({ local }, binding) => {
      if (hasCanonicalBinding('market.selectCategory', binding, 'category')) local.selectCategory?.(binding.id)
    },
  },
  'market.selectCommodity': {
    id: 'market.selectCommodity', label: 'Выбрать товар', description: 'Выбрать товар для ордера', icon: <Store size={16} />,
    compatiblePanels: ['market.commodities', 'overlay.pilotTrade'], minWidth: 4, minHeight: 2,
    labelFor: commodityLabel,
    isEnabled: dynamicEnabled('market.selectCommodity', 'commodity'), unavailableReason: dynamicReason('market.selectCommodity', 'commodity'),
    execute: (context, binding) => {
      if (hasCanonicalBinding('market.selectCommodity', binding, 'commodity')) {
        context.local.selectCommodity?.(binding.id, marketSelection(context)?.side ?? 'buy')
      }
    },
  },
  'market.selectSide': {
    id: 'market.selectSide', label: 'Сторона сделки', description: 'Выбрать покупку или продажу', icon: <Store size={16} />,
    compatiblePanels: ['market.commodities', 'overlay.pilotTrade'], minWidth: 3, minHeight: 1,
    labelFor: bindingLabel({ buy: 'Покупка', sell: 'Продажа' }, 'Сторона сделки'),
    isEnabled: dynamicEnabled('market.selectSide', 'marketSide'), unavailableReason: dynamicReason('market.selectSide', 'marketSide'),
    execute: ({ local }, binding) => {
      if (hasCanonicalBinding('market.selectSide', binding, 'marketSide')) local.selectSide?.(binding.id as 'buy' | 'sell')
    },
  },
  'market.quantity': {
    id: 'market.quantity', label: 'Количество', description: 'Изменить количество товара в ордере', icon: null,
    compatiblePanels: ['market.commodities', 'overlay.pilotTrade'], minWidth: 3, minHeight: 1,
    isEnabled: (context) => Boolean(marketSelection(context)?.maxQuantity),
    unavailableReason: (context) => marketSelection(context)?.unavailableReason ?? noMarketSelectionReason,
    execute: (context) => {
      const selection = marketSelection(context)
      if (selection) context.local.setQuantity?.(selection.quantity)
    },
  },
  'market.quantitySlider': {
    id: 'market.quantitySlider', label: 'Количество ползунком', description: 'Изменить количество товара ползунком', icon: null,
    compatiblePanels: ['market.commodities', 'overlay.pilotTrade'], minWidth: 4, minHeight: 1,
    isEnabled: (context) => Boolean(marketSelection(context)?.maxQuantity),
    unavailableReason: (context) => marketSelection(context)?.unavailableReason ?? noMarketSelectionReason,
    execute: (context) => {
      const selection = marketSelection(context)
      if (selection) context.local.setQuantity?.(selection.quantity)
    },
  },
  'market.max': {
    id: 'market.max', label: 'Max', description: 'Выбрать максимально доступное количество', icon: <Maximize2 size={16} />,
    compatiblePanels: ['market.commodities', 'overlay.pilotTrade'], minWidth: 2, minHeight: 1,
    isEnabled: (context) => Boolean(marketSelection(context)?.maxQuantity),
    unavailableReason: (context) => marketSelection(context)?.unavailableReason ?? noMarketSelectionReason,
    execute: (context) => {
      const selection = marketSelection(context)
      if (selection) context.local.setQuantity?.(selection.maxQuantity)
    },
  },
  'market.confirm': {
    id: 'market.confirm', label: 'Подтвердить сделку', description: 'Подтвердить покупку или продажу', icon: <Check size={17} />,
    compatiblePanels: ['market.commodities', 'overlay.pilotTrade'], minWidth: 4, minHeight: 1,
    isEnabled: (context) => {
      const selection = marketSelection(context)
      return Boolean(selection && !selection.unavailableReason)
    },
    unavailableReason: (context) => marketSelection(context)?.unavailableReason ?? noMarketSelectionReason,
    execute: ({ local }) => local.confirm?.(),
  },
  'overlay.close': {
    id: 'overlay.close', label: 'Закрыть панель', description: 'Закрыть текущую оверлейную панель', icon: <X size={17} />, hotkey: 'Escape',
    compatiblePanels: overlayPanels, minWidth: 2, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ closeOverlay }) => closeOverlay(),
  },
  'overlay.confirm': {
    id: 'overlay.confirm', label: 'Подтвердить', description: 'Подтвердить текущее действие', icon: <Check size={17} />,
    compatiblePanels: overlayPanels, minWidth: 3, minHeight: 1,
    isEnabled: ({ local }) => Boolean(local.confirm),
    unavailableReason: ({ local }) => local.confirm ? null : 'Подтверждение сейчас недоступно',
    execute: ({ local }) => local.confirm?.(),
  },
  'overlay.cancel': {
    id: 'overlay.cancel', label: 'Отмена', description: 'Отменить текущее действие', icon: <X size={17} />, hotkey: 'Escape',
    compatiblePanels: overlayPanels, minWidth: 3, minHeight: 1,
    isEnabled: alwaysEnabled, unavailableReason: noUnavailableReason,
    execute: ({ local, closeOverlay }) => {
      if (local.cancel) local.cancel()
      else closeOverlay()
    },
  },
}
