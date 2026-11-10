import { useEffect, useState } from 'react'
import type { CSSProperties, KeyboardEvent as ReactKeyboardEvent, MouseEvent as ReactMouseEvent } from 'react'
import { CheckCircle2 } from 'lucide-react'
import './App.css'
import { BottomHud } from './components/BottomHud'
import { LiveLoadout } from './components/planet/LiveLoadout'
import { InventoryPanel } from './components/planet/InventoryPanel'
import { ShipLoadout } from './components/planet/ShipLoadout'
import { JournalPanel } from './components/shared/JournalPanel'
import { NewsPanel } from './components/shared/NewsPanel'
import { Overlay } from './components/shared/Overlay'
import { PlayerPanel } from './components/shared/PlayerPanel'
import { RadialMenu } from './components/shared/RadialMenu'
import { SearchPanel } from './components/shared/SearchPanel'
import { SettingsPanel } from './components/shared/SettingsPanel'
import { UtilityBar } from './components/shared/UtilityBar'
import { useNotes } from './components/shared/notes'
import { SpaceScreen } from './components/SpaceScreen'
import { TopBar } from './components/TopBar'
import { targetInSystem } from './data/demo'
import { useOnCraftRuntime } from './runtime/useOnCraftRuntime'
import { InterfaceProvider, useInterface } from './ui/InterfaceContext'
import { LayoutEditor } from './ui/LayoutEditor'
import { LayoutRenderer } from './ui/LayoutRenderer'
import type { PanelContext } from './ui/panels'
import { useInterfacePreferences } from './ui/useInterfacePreferences'

type LegacyOverlayId = 'market' | 'dialogue' | 'help'

const legacyOverlayContent: Record<LegacyOverlayId, { title: string; reason: string }> = {
  market: { title: 'Торговый ряд', reason: 'Планетарные покупка и продажа пока недоступны: товарный рынок ещё не подключён' },
  dialogue: { title: 'Канал связи', reason: 'Планетарный диалог пока недоступен: сценарии собеседников ещё не подключены' },
  help: { title: 'Управление', reason: 'Справка пока недоступна: раздел справки ещё не подключён' },
}

const isEditableTarget = (target: EventTarget | null) => {
  if (!(target instanceof HTMLElement)) return false
  return target.isContentEditable || Boolean(target.closest('input, textarea, select, [contenteditable="true"]'))
}

const spaceInteractiveSelector = [
  'button',
  'a[href]',
  'input',
  'textarea',
  'select',
  'summary',
  '[contenteditable="true"]',
  '[role="button"]',
  '[role="link"]',
  '[role="checkbox"]',
  '[role="combobox"]',
  '[role="listbox"]',
  '[role="menuitem"]',
  '[role="menuitemcheckbox"]',
  '[role="menuitemradio"]',
  '[role="option"]',
  '[role="radio"]',
  '[role="searchbox"]',
  '[role="slider"]',
  '[role="spinbutton"]',
  '[role="switch"]',
  '[role="tab"]',
  '[role="textbox"]',
].join(', ')

const isSpaceInteractiveTarget = (target: EventTarget | null) => {
  if (isEditableTarget(target)) return true
  return target instanceof Element && Boolean(target.closest(spaceInteractiveSelector))
}

type ConfigurableOverlayId = 'map' | 'communication' | 'scan' | 'prices' | 'pilotTrade'

const configurableOverlayTitles: Record<ConfigurableOverlayId, string> = {
  map: 'Галактическая карта',
  communication: 'Канал связи',
  scan: 'Сканер',
  prices: 'Цены планеты',
  pilotTrade: 'Торговля с пилотом',
}

const isGuardedGameplayTarget = (target: EventTarget | null) => (
  target instanceof Element
  && Boolean(target.closest(spaceInteractiveSelector))
  && !target.closest('[data-command-id], [data-ui-editing-control]')
)

function AppContent() {
  const { state, dispatch, status, statusMessage, live } = useOnCraftRuntime()
  const [weaponsOpen, setWeaponsOpen] = useState(false)
  const [activeSlot, setActiveSlot] = useState(0)
  const [menuOpen, setMenuOpen] = useState(false)
  const { notes, addNote, removeNote } = useNotes()
  const { preferences, update: updatePreference } = useInterfacePreferences()
  const { state: layoutState, editing } = useInterface()
  const close = () => dispatch({ type: 'overlay/close' })
  const selectedTarget = targetInSystem(state.systemId, state.selectedTargetId, state.targets)
  const pilotSelected = selectedTarget?.targetType === 'ship'
    && (state.targetHull[selectedTarget.id] ?? selectedTarget.maxHull) > 0
  const legacyOverlay: LegacyOverlayId | null = state.overlay === 'market' || state.overlay === 'dialogue' || state.overlay === 'help'
    ? state.overlay
    : null
  const configurableOverlay = state.overlay && state.overlay in configurableOverlayTitles
    ? state.overlay as ConfigurableOverlayId
    : null
  const context: PanelContext = {
    state,
    dispatch,
    weaponsOpen,
    setWeaponsOpen,
    activeSlot,
    setActiveSlot,
    closeOverlay: close,
    local: {},
  }
  const shellStyle = {
    '--ui-scale': preferences.scale / 100,
    '--ui-inverse-scale': 100 / preferences.scale,
    '--ui-brightness': preferences.brightness / 100,
  } as CSSProperties

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (editing || event.repeat || event.ctrlKey || event.metaKey || event.altKey || isEditableTarget(event.target)) return
      const key = event.key.toLowerCase()
      if (key === 'escape') {
        if (state.overlay) return
        if (menuOpen) {
          setMenuOpen(false)
          return
        }
        if (weaponsOpen) {
          setWeaponsOpen(false)
          return
        }
        if (selectedTarget) {
          dispatch({ type: 'target/select', targetId: null })
          return
        }
        setMenuOpen(true)
        return
      }
      if (state.overlay || menuOpen) return
      if (event.code === 'Space' && isSpaceInteractiveTarget(event.target)) return

      if (key === '/') {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'search' })
      } else if (key === 'j') {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'quests' })
      } else if (key === 'p') {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'player' })
      } else if (key === 'm') {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'map' })
      } else if (key === 'i' && state.screen === 'planet') {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'inventory' })
      } else if (state.screen === 'space' && key === 't' && pilotSelected) {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'communication' })
      } else if (state.screen === 'space' && key === 'i' && selectedTarget) {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'scan' })
      } else if (state.screen === 'space' && key === 'w') {
        event.preventDefault()
        setWeaponsOpen((open) => !open)
      } else if (state.screen === 'space' && /^[1-5]$/.test(key)) {
        event.preventDefault()
        setActiveSlot(Number(key) - 1)
        setWeaponsOpen(true)
      } else if (state.screen === 'space' && event.code === 'Space') {
        event.preventDefault()
        dispatch({ type: 'turn/end' })
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [dispatch, editing, menuOpen, state.screen, state.overlay, selectedTarget, pilotSelected, weaponsOpen])

  const guardClick = (event: ReactMouseEvent<HTMLDivElement>) => {
    if (!editing || !isGuardedGameplayTarget(event.target)) return
    event.preventDefault()
    event.stopPropagation()
  }
  const guardKeyDown = (event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (!editing || event.key === 'Tab' || !isGuardedGameplayTarget(event.target)) return
    event.preventDefault()
    event.stopPropagation()
  }

  return (
    <div
      className={`game-shell screen-${state.screen}`}
      style={shellStyle}
      data-testid="game-shell"
      data-theme={layoutState.present.themeId}
      data-editing={editing}
      data-runtime={live ? 'live' : 'demo'}
      data-runtime-status={status}
      data-reduced-motion={preferences.reducedMotion}
      data-hints={preferences.hints}
      onClickCapture={guardClick}
      onKeyDownCapture={guardKeyDown}
    >
      <LayoutEditor screenId={configurableOverlay ?? state.screen} />
      <div className={`runtime-status runtime-${status}`} role="status" title={statusMessage}>
        <span aria-hidden="true" />{live ? 'ИГРА' : 'ДЕМО'}<small>{statusMessage}</small>
      </div>
      <TopBar state={state} resources={<></>} />
      <main className="game-main" style={{ position: 'relative' }}>
        {state.screen === 'space' ? (
          <div style={{ position: 'absolute', inset: 0 }}>
            <SpaceScreen
              state={state}
              dispatch={dispatch}
              weaponsOpen={weaponsOpen}
              activeSlot={activeSlot}
              onWeaponsOpenChange={setWeaponsOpen}
              onActiveSlotChange={setActiveSlot}
              variant="scene"
              externalCommands
            >
              <LayoutRenderer screenId="space" workspace="hud" context={context} />
            </SpaceScreen>
          </div>
        ) : (
          <LayoutRenderer screenId={state.screen} workspace="hud" context={context} />
        )}
      </main>
      <UtilityBar state={state} dispatch={dispatch} onMenu={() => setMenuOpen(true)} />
      {/*
        Нижний HUD живёт в двух раскладках по-разному и монтируется один раз:
        - космос: внутри `space.screen` как панель `space.hud`
        - город: отдельной полосой под рабочей областью
        Если рисовать его ещё и здесь для космоса, на экране окажутся два
        одинаковых `bottom-hud` и кнопки перестанут быть уникальными.
      */}
      {state.screen === 'planet' && <BottomHud state={state} dispatch={dispatch} externalCommands />}

      {configurableOverlay && (
        <Overlay title={configurableOverlayTitles[configurableOverlay]} onClose={close} editing={editing} externalCommands>
          <LayoutRenderer screenId={configurableOverlay} workspace="overlay" context={context} />
        </Overlay>
      )}
      {state.overlay === 'player' && (
        <Overlay title="Пилот" onClose={close} editing={editing}><PlayerPanel state={state} dispatch={dispatch} /></Overlay>
      )}
      {state.overlay === 'ship' && (
        <Overlay title="Корабль и комплектация" onClose={close} editing={editing}>
          {live ? <LiveLoadout state={state} dispatch={dispatch} externalCommands={false} /> : <ShipLoadout state={state} dispatch={dispatch} />}
        </Overlay>
      )}
      {state.overlay === 'inventory' && (
        <Overlay title="Инвентарь" onClose={close} editing={editing}><InventoryPanel state={state} dispatch={dispatch} /></Overlay>
      )}
      {state.overlay === 'search' && (
        <Overlay title="Поиск" onClose={close} editing={editing}>
          <SearchPanel state={state} dispatch={dispatch} notes={notes} onAddNote={addNote} onRemoveNote={removeNote} />
        </Overlay>
      )}
      {state.overlay === 'news' && (
        <Overlay title="Новости" onClose={close} editing={editing}><NewsPanel state={state} notes={notes} onAddNote={addNote} /></Overlay>
      )}
      {state.overlay === 'quests' && (
        <Overlay title="Журнал заданий" onClose={close} editing={editing}><JournalPanel state={state} dispatch={dispatch} /></Overlay>
      )}
      {state.overlay === 'settings' && (
        <Overlay title="Настройки" onClose={close} editing={editing}><SettingsPanel preferences={preferences} onChange={updatePreference} /></Overlay>
      )}
      {legacyOverlay && (
        <Overlay title={legacyOverlayContent[legacyOverlay].title} onClose={close} editing={editing}>
          <p className="overlay-note">{legacyOverlayContent[legacyOverlay].reason}</p>
        </Overlay>
      )}
      {menuOpen && <RadialMenu dispatch={dispatch} onClose={() => setMenuOpen(false)} />}

      {state.notice && (
        <div className="toast" role="status">
          <CheckCircle2 size={18} />
          <span>{state.notice}</span>
        </div>
      )}
    </div>
  )
}

interface AppProps {
  initialEditing?: boolean
}

export default function App({ initialEditing = false }: AppProps) {
  return <InterfaceProvider initialEditing={initialEditing}><AppContent /></InterfaceProvider>
}
