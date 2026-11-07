import type { GameState, SpaceTarget, SystemId, TargetId } from '../types'

export const demoTargets: SpaceTarget[] = [
  { id: 'earth', systemId: 'sol', targetType: 'planet', maxHull: 0, name: 'Земля', kind: 'Обитаемая планета', faction: 'Содружество', distance: 2400, routeDays: 2, fuelCost: 0, scanDefense: 0, modules: [], cargo: [], x: 55, y: 38, hostile: false, inRadar: true },
  { id: 'station', systemId: 'sol', targetType: 'station', maxHull: 0, name: 'Гелиос', kind: 'Торговая станция', faction: 'Свободный порт', distance: 5180, routeDays: 3, fuelCost: 0, scanDefense: 20, modules: ['Склад'], cargo: ['Пищевые блоки'], x: 78, y: 20, hostile: false, inRadar: true },
  { id: 'trader', systemId: 'sol', targetType: 'ship', maxHull: 100, name: 'Мирка', kind: 'Торговец', faction: 'Нейтральный пилот', distance: 1900, routeDays: 2, fuelCost: 0, scanDefense: 28, modules: ['Двигатель MK I', 'Сканер MK I'], cargo: ['Медицина ×4'], x: 68, y: 67, hostile: false, inRadar: true },
  { id: 'pirate', systemId: 'sol', targetType: 'ship', maxHull: 64, name: 'Ржавый', kind: 'Корсар', faction: 'Враждебный контакт', distance: 860, routeDays: 1, fuelCost: 0, scanDefense: 72, modules: ['Импульсный лазер'], cargo: ['Неизвестно'], x: 81, y: 55, hostile: true, inRadar: true },
  { id: 'jump-vega', systemId: 'sol', targetType: 'jump', destinationSystem: 'vega', maxHull: 0, name: 'Вега', kind: 'Точка перехода', faction: 'Направленный маршрут', distance: 6200, routeDays: 2, fuelCost: 8, scanDefense: 0, modules: [], cargo: [], x: 20, y: 23, hostile: false, inRadar: true },
  { id: 'vega-haven', systemId: 'vega', targetType: 'station', maxHull: 0, name: 'Анклав', kind: 'Торговая станция', faction: 'Внешний предел', distance: 1800, routeDays: 1, fuelCost: 0, scanDefense: 24, modules: ['Склад'], cargo: ['Медицина'], x: 64, y: 32, hostile: false, inRadar: true },
  { id: 'vega-raider', systemId: 'vega', targetType: 'ship', maxHull: 80, name: 'Клинок', kind: 'Корсар', faction: 'Внешний предел', distance: 1400, routeDays: 1, fuelCost: 0, scanDefense: 40, modules: ['Импульсный лазер'], cargo: ['Неизвестно'], x: 72, y: 62, hostile: true, inRadar: true },
]

export const targetsForSystem = (systemId: SystemId, targets: SpaceTarget[] = demoTargets) => targets.filter((target) => target.systemId === systemId)
export const targetInSystem = (systemId: SystemId, targetId: TargetId | null, targets: SpaceTarget[] = demoTargets) => targets.find((target) => target.systemId === systemId && target.id === targetId) ?? null

export const initialGameState: GameState = {
  screen: 'space', planetMode: 'port', overlay: null, systemId: 'sol', targets: demoTargets, selectedTargetId: 'earth', route: null,
  turn: 12, credits: 12840, fuel: 38, hull: 76, damageReduction: 18, cargoCapacity: 42, scannerPower: 55, shipSpeed: 240,
  shipName: '«Заводной»', locationName: 'Система Сол · свободное пространство',
  player: {
    id: 'ranger-01',
    name: 'Рейнджер',
    reputation: { federation: 32, rangers: 25, pirates: -15 },
  },
  weapons: [
    { slotIndex: 0, moduleId: 'laser-mk2', name: 'Лазер MK II', damage: 14, range: 1200, initiative: 8, damageType: 'energy', targetId: null },
    { slotIndex: 1, moduleId: 'missile-mk1', name: 'Ракеты ×6', damage: 28, range: 2500, initiative: 5, damageType: 'explosive', targetId: null },
    { slotIndex: 2, moduleId: 'pulse-mk1', name: 'Импульс', damage: 10, range: 1600, initiative: 10, damageType: 'energy', targetId: null },
    { slotIndex: 3, moduleId: 'laser-mk1', name: 'Лазер MK I', damage: 8, range: 1000, initiative: 7, damageType: 'energy', targetId: null },
    { slotIndex: 4, moduleId: null, name: 'Пустой слот', damage: 0, range: 0, initiative: 0, damageType: 'energy', targetId: null },
  ],
  targetHull: { trader: 100, pirate: 64, 'vega-raider': 80 },
  modules: [
    { id: 'laser-mk2', name: 'Лазер MK II', slot: 'weapon', damageType: 'energy', price: 0, stock: 0, condition: 84, stats: { Урон: 14, Дальность: 1200, Инициатива: 8 } },
    { id: 'missile-mk1', name: 'Ракеты ×6', slot: 'weapon', damageType: 'explosive', price: 0, stock: 0, condition: 80, stats: { Урон: 28, Дальность: 2500, Инициатива: 5 } },
    { id: 'pulse-mk1', name: 'Импульс', slot: 'weapon', damageType: 'energy', price: 0, stock: 0, condition: 82, stats: { Урон: 10, Дальность: 1600, Инициатива: 10 } },
    { id: 'laser-mk1', name: 'Лазер MK I', slot: 'weapon', damageType: 'energy', price: 0, stock: 0, condition: 76, stats: { Урон: 8, Дальность: 1000, Инициатива: 7 } },
    { id: 'scanner-mk1', name: 'Сканер MK I', slot: 'scanner', price: 0, stock: 0, condition: 79, stats: { Мощность: 55, Дальность: 6000 } },
    { id: 'engine-mk2', name: 'Двигатель MK II', slot: 'engine', price: 0, stock: 0, condition: 88, stats: { Скорость: 240, Масса: 22 } },
    { id: 'laser-mk3', name: 'Лазер MK III', slot: 'weapon', damageType: 'energy', price: 2400, stock: 2, condition: 100, stats: { Урон: 22, Дальность: 1500, Инициатива: 9 } },
    { id: 'scanner-mk2', name: 'Сканер MK II', slot: 'scanner', price: 1800, stock: 1, condition: 96, stats: { Мощность: 72, Дальность: 8000 } },
    { id: 'engine-mk3', name: 'Двигатель MK III', slot: 'engine', price: 3200, stock: 1, condition: 91, stats: { Скорость: 320, Масса: 18 } },
    { id: 'pulse-mk2', name: 'Импульс MK II', slot: 'weapon', damageType: 'energy', price: 1500, stock: 3, condition: 100, stats: { Урон: 16, Дальность: 1800, Инициатива: 11 } },
  ],
  cargoModules: [],
  installedModules: {
    'weapon-1': 'laser-mk2', 'weapon-2': 'missile-mk1', 'weapon-3': 'pulse-mk1', 'weapon-4': 'laser-mk1',
    scanner: 'scanner-mk1', engine: 'engine-mk2',
  },
  commodities: [
    { id: 'food', name: 'Пищевые блоки', category: 'food', price: 40, sellPrice: 24, stock: 20, owned: 6, trend: -4, legal: true },
    { id: 'medicine', name: 'Медицина', category: 'luxury', price: 180, sellPrice: 122, stock: 7, owned: 2, trend: 12, legal: true },
    { id: 'parts', name: 'Машинные части', category: 'industrial', price: 95, sellPrice: 61, stock: 14, owned: 4, trend: 3, legal: true },
    { id: 'nanites', name: 'Нелегальные наниты', category: 'restricted', price: 420, sellPrice: 310, stock: 2, owned: 0, trend: 18, legal: false },
  ],
  notice: null,
}
