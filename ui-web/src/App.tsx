import { useEffect, useState } from 'react'
import type { KeyboardEvent as ReactKeyboardEvent, MouseEvent as ReactMouseEvent } from 'react'
import { CheckCircle2 } from 'lucide-react'
import './App.css'
import { BottomHud } from './components/BottomHud'
import { Overlay } from './components/shared/Overlay'
import { SpaceScreen } from './components/SpaceScreen'
import { TopBar } from './components/TopBar'
import { targetInSystem } from './data/demo'
import { useOnCraftRuntime } from './runtime/useOnCraftRuntime'
import { InterfaceProvider, useInterface } from './ui/InterfaceContext'
import { LayoutEditor } from './ui/LayoutEditor'
import { LayoutRenderer } from './ui/LayoutRenderer'
import type { PanelContext } from './ui/panels'

type LegacyOverlayId = 'ship' | 'quests' | 'market' | 'dialogue' | 'help'

const legacyOverlayContent: Record<LegacyOverlayId, { title: string; reason: string }> = {
  ship: { title: 'Корабль и комплектация', reason: 'Управление кораблём пока недоступно: установка модулей ещё не подключена' },
  quests: { title: 'Журнал заданий', reason: 'Журнал пока недоступен: состояние заданий ещё не подключено' },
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
  const { state: layoutState, editing } = useInterface()
  const close = () => dispatch({ type: 'overlay/close' })
  const selectedTarget = targetInSystem(state.systemId, state.selectedTargetId, state.targets)
  const pilotSelected = selectedTarget?.targetType === 'ship'
    && (state.targetHull[selectedTarget.id] ?? selectedTarget.maxHull) > 0
  const legacyOverlay: LegacyOverlayId | null = state.overlay === 'ship' || state.overlay === 'quests' || state.overlay === 'market' || state.overlay === 'dialogue' || state.overlay === 'help'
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

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (editing || event.repeat || event.ctrlKey || event.metaKey || event.altKey || isEditableTarget(event.target)) return
      const key = event.key.toLowerCase()
      if (key === 'escape') {
        if (state.overlay) return
        if (weaponsOpen) {
          setWeaponsOpen(false)
          return
        }
        dispatch({ type: 'target/select', targetId: null })
        return
      }
      if (state.screen !== 'space' || state.overlay) return
      if (event.code === 'Space' && isSpaceInteractiveTarget(event.target)) return

      if (key === 'm') {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'map' })
      } else if (key === 't' && pilotSelected) {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'communication' })
      } else if (key === 'i' && selectedTarget) {
        event.preventDefault()
        dispatch({ type: 'overlay/open', overlay: 'scan' })
      } else if (key === 'w') {
        event.preventDefault()
        setWeaponsOpen((open) => !open)
      } else if (/^[1-5]$/.test(key)) {
        event.preventDefault()
        setActiveSlot(Number(key) - 1)
        setWeaponsOpen(true)
      } else if (event.code === 'Space') {
        event.preventDefault()
        dispatch({ type: 'turn/end' })
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [dispatch, editing, state.screen, state.overlay, selectedTarget, pilotSelected, weaponsOpen])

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
      data-testid="game-shell"
      data-theme={layoutState.present.themeId}
      data-editing={editing}
      data-runtime={live ? 'live' : 'demo'}
      data-runtime-status={status}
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
      {state.screen === 'planet' && <BottomHud state={state} dispatch={dispatch} externalCommands />}

      {configurableOverlay && (
        <Overlay title={configurableOverlayTitles[configurableOverlay]} onClose={close} editing={editing} externalCommands>
          <LayoutRenderer screenId={configurableOverlay} workspace="overlay" context={context} />
        </Overlay>
      )}
      {legacyOverlay && (
        <Overlay title={legacyOverlayContent[legacyOverlay].title} onClose={close} editing={editing}>
          <p className="overlay-note">{legacyOverlayContent[legacyOverlay].reason}</p>
        </Overlay>
      )}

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
