import { useCallback, useEffect, useState } from 'react'
import {
  BookOpen,
  Building2,
  ChevronRight,
  MessageCircle,
  PackageOpen,
  Rocket,
  ScrollText,
  Ship,
  Store,
  UserRound,
  Wrench,
} from 'lucide-react'
import type { Dispatch, GameState, PlanetMode } from '../types'
import type { CommandLocalHandlers } from '../ui/commands'
import { CommodityMarket } from './planet/CommodityMarket'
import { EquipmentShop } from './planet/EquipmentShop'
import { ShipLoadout } from './planet/ShipLoadout'

interface PlanetScreenProps {
  state: GameState
  dispatch: Dispatch
  registerLocal?: (handlers: CommandLocalHandlers) => void
  showModeContent?: boolean
  externalCommands?: boolean
}

type FacilityId = 'spaceport' | 'bar' | 'archive'

const facilities = {
  spaceport: {
    name: 'Космопорт «Восток»',
    short: 'Космопорт',
    subtitle: 'Ангар 04 · корабль пришвартован',
    description: 'Техники уже проверили посадочные стойки. Можно обслужить корабль или запросить коридор вылета.',
    npc: 'Диспетчер Сев',
    role: 'Служба вылета · Морн',
    quote: '«Задержка — 40 секунд. Причина: предыдущий пилот назвал это “быстрым вылетом”.»',
    icon: Rocket,
  },
  bar: {
    name: 'Бар «Дальний причал»',
    short: 'Бар',
    subtitle: '3 собеседника · 2 слуха',
    description: 'Пилоты обмениваются маршрутами и долгами. Здесь начинаются работа, диалоги и необязательные проблемы.',
    npc: 'Гоббар',
    role: 'Торговец информацией',
    quote: '«Слух бесплатный. Проверенный слух — двести. Слух, после которого ты вернёшься живым, — пятьсот.»',
    icon: UserRound,
  },
  archive: {
    name: 'Главный Архив',
    short: 'Архив',
    subtitle: 'Очередь: 4 формы · 12 минут',
    description: 'Разрешения, задания и репутация Содружества. Текущее дело отмечено как срочное — то есть рассмотрят сегодня.',
    npc: 'Начальница Кел-Ан',
    role: 'Хранительница Архива · Реглан',
    quote: '«Ваш пакет данных принят. Основание для благодарности уже оформлено по форме 8-А.»',
    icon: BookOpen,
  },
}

const modeTabs: { id: PlanetMode; label: string; icon: typeof Rocket }[] = [
  { id: 'port', label: 'Космопорт', icon: Rocket },
  { id: 'equipment', label: 'Оборудование', icon: Wrench },
  { id: 'market', label: 'Товарный рынок', icon: Store },
  { id: 'ship', label: 'Корабль', icon: Ship },
]

export function PlanetScreen({
  state,
  dispatch,
  registerLocal,
  showModeContent = true,
  externalCommands = false,
}: PlanetScreenProps) {
  const [facility, setFacility] = useState<FacilityId>('spaceport')
  const current = facilities[facility]
  const Icon = current.icon
  const activeTab = modeTabs.find((tab) => tab.id === state.planetMode) ?? modeTabs[0]

  const primaryAction = useCallback(() => {
    if (facility === 'spaceport') dispatch({ type: 'planet/mode', mode: 'ship' })
    else dispatch({ type: 'overlay/open', overlay: 'dialogue' })
  }, [dispatch, facility])

  useEffect(() => {
    registerLocal?.({
      selectFacility: (id) => {
        if (id === 'spaceport' || id === 'bar' || id === 'archive') setFacility(id)
      },
      primary: primaryAction,
      getPlanetSelection: () => ({ facility }),
    })
  }, [facility, primaryAction, registerLocal])

  const navigateTab = (event: React.KeyboardEvent<HTMLButtonElement>, index: number) => {
    let nextIndex: number | null = null
    if (event.key === 'ArrowRight') nextIndex = (index + 1) % modeTabs.length
    if (event.key === 'ArrowLeft') nextIndex = (index - 1 + modeTabs.length) % modeTabs.length
    if (event.key === 'Home') nextIndex = 0
    if (event.key === 'End') nextIndex = modeTabs.length - 1
    if (nextIndex === null) return
    event.preventDefault()
    const next = modeTabs[nextIndex]
    dispatch({ type: 'planet/mode', mode: next.id })
    document.getElementById(`planet-tab-${next.id}`)?.focus()
  }

  return (
    <section className="planet-screen" aria-label="Планетарный интерфейс">
      <div className="planet-command-bar">
        {!externalCommands && <div className="planet-tabs" role="tablist" aria-label="Разделы планеты">
          {modeTabs.map((tab, index) => {
            const TabIcon = tab.icon
            return (
              <button
                key={tab.id}
                id={`planet-tab-${tab.id}`}
                type="button"
                role="tab"
                aria-selected={state.planetMode === tab.id}
                aria-controls="planet-mode-panel"
                tabIndex={state.planetMode === tab.id ? 0 : -1}
                className={state.planetMode === tab.id ? 'active' : ''}
                onClick={() => dispatch({ type: 'planet/mode', mode: tab.id })}
                onKeyDown={(event) => navigateTab(event, index)}
              >
                <TabIcon size={16} />{tab.label}
              </button>
            )
          })}
        </div>}
        {!externalCommands && <button type="button" className="primary-button planet-takeoff-command" onClick={() => dispatch({ type: 'screen/takeoff' })}>
          <Rocket size={17} />Взлететь
        </button>}
      </div>

      <div id="planet-mode-panel" className="planet-mode-content" role="tabpanel" aria-labelledby={`planet-tab-${activeTab.id}`}>
        {showModeContent && state.planetMode === 'equipment' && <EquipmentShop state={state} dispatch={dispatch} />}
        {showModeContent && state.planetMode === 'ship' && <ShipLoadout state={state} dispatch={dispatch} />}
        {showModeContent && state.planetMode === 'market' && <CommodityMarket state={state} dispatch={dispatch} />}
        {state.planetMode === 'port' && (
          <div className="planet-grid">
            <aside className={externalCommands ? 'left-rail planet-facilities configurable' : 'left-rail planet-facilities'}>
              <div className="rail-title"><span className="eyebrow">Столичный сектор</span><h2>Куда отправимся?</h2></div>
              {!externalCommands && <nav className="facility-list" aria-label="Доступные места на планете">
                {(Object.keys(facilities) as FacilityId[]).map((id) => {
                  const item = facilities[id]
                  const FacilityIcon = item.icon
                  return (
                    <button key={id} type="button" className={facility === id ? 'facility-button active' : 'facility-button'} onClick={() => setFacility(id)} aria-pressed={facility === id}>
                      <span className="facility-icon"><FacilityIcon size={20} /></span>
                      <span><strong>{item.short}</strong><small>{item.subtitle}</small></span>
                      <ChevronRight size={17} />
                    </button>
                  )
                })}
              </nav>}
              <section className="panel planet-note">
                <Building2 size={18} />
                <p><strong>Город продолжает жить</strong><span>Пока вы на поверхности, корабли в системе движутся по расписанию.</span></p>
              </section>
              {!externalCommands && <button type="button" className="action-button port-equipment-link" onClick={() => dispatch({ type: 'planet/mode', mode: 'equipment' })}>
                <PackageOpen size={17} />Магазин оборудования
              </button>}
            </aside>

            <section className="planet-scene" aria-label="Вид на столичный сектор Земли">
              <div className="planet-scene-shade" />
              <div className="planet-heading">
                <span className="location-chip">ЗЕМЛЯ · ПОСАДКА ЗАВЕРШЕНА</span>
                <h1>{current.name}</h1>
                <p>{current.subtitle}</p>
              </div>
              <div className="facility-focus">
                <span className="facility-focus-icon"><Icon size={28} strokeWidth={1.4} /></span>
                <div><span className="eyebrow">Выбранное место</span><h2>{current.name}</h2><p>{current.description}</p></div>
                {!externalCommands && <div className="facility-actions">
                  <button type="button" className="primary-button" onClick={primaryAction}>
                    {facility === 'spaceport' ? <Ship size={17} /> : <MessageCircle size={17} />}
                    {facility === 'spaceport' ? 'Корабль и ангар' : 'Начать разговор'}
                  </button>
                  {facility === 'spaceport' && <button type="button" className="action-button" onClick={() => dispatch({ type: 'notice', message: 'Диагностика завершена · повреждений модулей нет' })}><Wrench size={16} />Диагностика</button>}
                  {facility === 'archive' && <button type="button" className="action-button" onClick={() => dispatch({ type: 'overlay/open', overlay: 'quests' })}><ScrollText size={16} />Дела Архива</button>}
                </div>}
              </div>
            </section>

            <aside className="right-rail planet-side">
              <section className="panel npc-panel">
                <div className="npc-portrait"><UserRound size={38} strokeWidth={1.1} /><span className="online-dot" /></div>
                <div className="npc-title"><span className="eyebrow">Собеседник</span><h2>{current.npc}</h2><p>{current.role}</p></div>
                <blockquote>{current.quote}</blockquote>
                {!externalCommands && <button type="button" className="action-button full-width" onClick={() => dispatch({ type: 'overlay/open', overlay: 'dialogue' })}><MessageCircle size={16} />Открыть диалог</button>}
              </section>

              <section className="panel local-quest">
                <div className="panel-heading"><span className="eyebrow">Дело по месту</span><ScrollText size={16} /></div>
                <h2>Тихий канал</h2>
                <p>{facility === 'archive' ? 'Пакет данных можно передать начальнице Кел-Ан.' : 'Начальница Кел-Ан ждёт пакет данных в Главном Архиве.'}</p>
                {!externalCommands && <button type="button" className="text-button" onClick={() => { setFacility('archive'); dispatch({ type: 'notice', message: 'Маршрут по городу построен · Главный Архив' }) }}>Показать цель <ChevronRight size={15} /></button>}
              </section>

              {!externalCommands && <button type="button" className="planet-takeoff" onClick={() => dispatch({ type: 'screen/takeoff' })}><Rocket size={20} /><span><strong>Вернуться на орбиту</strong><small>Коридор вылета доступен</small></span><ChevronRight size={18} /></button>}
            </aside>
          </div>
        )}
      </div>
    </section>
  )
}
