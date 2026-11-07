import type { ReactNode } from 'react'
import { PlanetScreen } from '../components/PlanetScreen'
import { SpaceScreen } from '../components/SpaceScreen'
import { TopBar } from '../components/TopBar'
import { EquipmentShop } from '../components/planet/EquipmentShop'
import { CommodityMarket } from '../components/planet/CommodityMarket'
import { LiveLoadout } from '../components/planet/LiveLoadout'
import { LiveMarket } from '../components/planet/LiveMarket'
import { LivePlanetPanel } from '../components/planet/LivePlanetPanel'
import { ShipLoadout } from '../components/planet/ShipLoadout'
import { CommunicationPanel } from '../components/space/CommunicationPanel'
import { ContextActions } from '../components/space/ContextActions'
import { GalaxyMap } from '../components/space/GalaxyMap'
import { PilotTrade } from '../components/space/PilotTrade'
import { PriceSummary } from '../components/space/PriceSummary'
import { ScanPanel } from '../components/space/ScanPanel'
import { targetInSystem } from '../data/demo'
import type { CommandContext, CommandLocalHandlers } from './commands'

export interface PanelContext extends CommandContext {
  activeSlot: number
  registerLocal?: (handlers: CommandLocalHandlers) => void
}

export interface PanelDefinition {
  id: string
  label: string
  description: string
  icon: ReactNode
  minWidth: number
  minHeight: number
  render: (context: PanelContext) => ReactNode
}

const panel = (
  id: string,
  label: string,
  description: string,
  minWidth: number,
  minHeight: number,
  render: (context: PanelContext) => ReactNode,
): PanelDefinition => ({ id, label, description, icon: null, minWidth, minHeight, render })

export const panelRegistry: Readonly<Record<string, PanelDefinition>> = {
  'topbar.resources': panel('topbar.resources', 'Ресурсы игрока', 'Кредиты, топливо, корпус, защита и игровой ход', 12, 1, (context) => (
    <TopBar state={context.state} variant="resources" />
  )),
  'space.weaponToggle': panel('space.weaponToggle', 'Переключение оружия', 'Показать или скрыть оружейный режим', 3, 2, () => null),
  'space.context': panel('space.context', 'Действия с целью', 'Маршрут и контекстные действия выбранной цели', 10, 2, (context) => {
    const target = targetInSystem(context.state.systemId, context.state.selectedTargetId, context.state.targets)
    if (!target) return null
    return (
      <ContextActions
        target={target}
        route={context.state.route}
        currentHull={context.state.targetHull[target.id] ?? target.maxHull}
        dispatch={context.dispatch}
        registerLocal={context.registerLocal}
        externalCommands
      />
    )
  }),
  'space.screen': panel('space.screen', 'Тактическая сцена', 'Объекты текущей системы и оружейный режим', 12, 8, (context) => (
    <SpaceScreen
      state={context.state}
      dispatch={context.dispatch}
      weaponsOpen={context.weaponsOpen}
      activeSlot={context.activeSlot}
      onWeaponsOpenChange={context.setWeaponsOpen}
      onActiveSlotChange={context.setActiveSlot}
      variant="scene"
    />
  )),
  'space.hud': panel('space.hud', 'Команды корабля', 'Основные команды и состояние корабля', 12, 2, (context) => (
    <SpaceScreen state={context.state} dispatch={context.dispatch} variant="hud" />
  )),
  'space.weapons': panel('space.weapons', 'Оружие', 'Оружейные слоты и назначение целей', 8, 2, (context) => (
    <SpaceScreen
      state={context.state}
      dispatch={context.dispatch}
      weaponsOpen={context.weaponsOpen}
      activeSlot={context.activeSlot}
      onActiveSlotChange={context.setActiveSlot}
      variant="weapons"
    />
  )),
  'space.radar': panel('space.radar', 'Радар', 'Выбор объектов текущей системы', 5, 5, (context) => (
    <SpaceScreen state={context.state} dispatch={context.dispatch} variant="radar" />
  )),
  'planet.screen': panel('planet.screen', 'Планетарный интерфейс', 'Разделы и места на планете', 16, 3, (context) => (
    context.state.runtime === 'live'
      ? <LivePlanetPanel state={context.state} dispatch={context.dispatch} />
      : <PlanetScreen state={context.state} dispatch={context.dispatch} registerLocal={context.registerLocal} showModeContent={false} externalCommands />
  )),
  'equipment.shop': panel('equipment.shop', 'Оборудование', 'Каталог и покупка модулей', 14, 9, (context) => (
    context.state.runtime === 'live'
      ? <LiveMarket state={context.state} dispatch={context.dispatch} group="equipment" />
      : <EquipmentShop state={context.state} dispatch={context.dispatch} registerLocal={context.registerLocal} externalCommands />
  )),
  'loadout.ship': panel('loadout.ship', 'Комплектация', 'Слоты корабля и установка модулей', 14, 9, (context) => (
    context.state.runtime === 'live'
      ? <LiveLoadout state={context.state} dispatch={context.dispatch} />
      : <ShipLoadout state={context.state} dispatch={context.dispatch} registerLocal={context.registerLocal} externalCommands />
  )),
  'market.commodities': panel('market.commodities', 'Товарный рынок', 'Покупка и продажа товаров', 14, 9, (context) => (
    context.state.runtime === 'live'
      ? <LiveMarket state={context.state} dispatch={context.dispatch} />
      : <CommodityMarket state={context.state} dispatch={context.dispatch} registerLocal={context.registerLocal} externalCommands />
  )),
  'overlay.map': panel('overlay.map', 'Галактическая карта', 'Маршрут между системами', 12, 8, (context) => (
    <GalaxyMap state={context.state} dispatch={context.dispatch} />
  )),
  'overlay.communication': panel('overlay.communication', 'Канал связи', 'Переговоры с выбранным пилотом', 10, 7, (context) => (
    <CommunicationPanel state={context.state} dispatch={context.dispatch} />
  )),
  'overlay.scan': panel('overlay.scan', 'Сканер', 'Результаты сканирования выбранной цели', 8, 6, (context) => (
    <ScanPanel state={context.state} />
  )),
  'overlay.prices': panel('overlay.prices', 'Цены планеты', 'Сводка планетарных цен', 10, 6, (context) => (
    <PriceSummary commodities={context.state.commodities} />
  )),
  'overlay.pilotTrade': panel('overlay.pilotTrade', 'Торговля с пилотом', 'Прямой обмен товарами', 12, 8, (context) => (
    <PilotTrade state={context.state} dispatch={context.dispatch} registerLocal={context.registerLocal} externalCommands />
  )),
}
