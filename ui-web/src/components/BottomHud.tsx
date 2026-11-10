import { Map, MessageCircle, Navigation, Rocket, ScanLine, Crosshair } from 'lucide-react'
import { targetInSystem } from '../data/demo'
import type { Dispatch, GameState } from '../types'
import { Body, Center, Footer } from './hud/BottomHudSlots'

interface BottomHudProps {
  state: GameState
  dispatch: Dispatch
  weaponsOpen?: boolean
  onWeaponsOpenChange?: (open: boolean) => void
  externalCommands?: boolean
  /**
   * Набор слотов полосы.
   *
   * - `city` — док в городе: корпус и статус, действие «Вылет» снаружи.
   * - `space` — док в космосе: корпус, статус, командная строка, скорость и ход.
   * - `space-status` — только корпус и статус; панель `space.hud`, где команды
   *   уже рисует сцена через `ContextActions`.
   *
   * Раньше различие задавалось через `state.screen`, и одна и та же полоса
   * приезжала на экран дважды — из `App.tsx` и из панели раскладки.
   * Явный вариант снимает эту двусмысленность.
   */
  variant?: 'city' | 'space' | 'space-status'
}

/**
 * Нижняя полоса HUD.
 *
 * Разметка живёт в `hud/BottomHudSlots` — здесь только композиция слотов.
 * Раньше этот файл и ветка `variant === 'hud'` в `SpaceScreen` содержали две
 * копии одного `<footer>`, и они разошлись: в космосе не было командной
 * строки, в городе не было «Завершить ход». Теперь различие — это набор
 * слотов, а не вторая копия разметки.
 */
export function BottomHud({ state, dispatch, weaponsOpen = false, onWeaponsOpenChange, externalCommands = false, variant = 'city' }: BottomHudProps) {
  const selected = targetInSystem(state.systemId, state.selectedTargetId, state.targets)
  const showCommands = variant === 'space'
  const showFlightActions = variant === 'space'

  return (
    <footer className="bottom-hud">
      <Body state={state} dispatch={dispatch} />

      <div className="hud-center">
        <Center state={state} dispatch={dispatch} />
        {showCommands && (
          <div className="hud-command-bar" role="group" aria-label="Команды корабля">
            <button type="button" onClick={() => dispatch({ type: 'overlay/open', overlay: 'map' })} aria-pressed={state.overlay === 'map'}><Map size={14} />Карта M</button>
            <button type="button" disabled={!selected} aria-describedby="autopilot-reason" onClick={() => selected && dispatch({ type: 'route/set', targetId: selected.id })}><Navigation size={14} />Автопилот</button>
            <span id="autopilot-reason" className="sr-only">Выберите объект текущей системы для автопилота</span>
            <button type="button" aria-pressed={weaponsOpen} aria-controls="weapon-rail" onClick={() => onWeaponsOpenChange?.(!weaponsOpen)}><Crosshair size={14} />Оружие W</button>
            <button type="button" disabled={!selected} aria-describedby="communication-reason" onClick={() => dispatch({ type: 'overlay/open', overlay: 'communication' })}><MessageCircle size={14} />Связь T</button>
            <span id="communication-reason" className="sr-only">Выберите корабль для связи</span>
            <button type="button" disabled={!selected} aria-describedby="scanner-reason" onClick={() => dispatch({ type: 'overlay/open', overlay: 'scan' })}><ScanLine size={14} />Сканер I</button>
            <span id="scanner-reason" className="sr-only">Выберите объект для сканирования</span>
          </div>
        )}
      </div>

      {showFlightActions ? (
        <Footer state={state} dispatch={dispatch} />
      ) : (
        <div className="hud-flight-actions">
          {!externalCommands && (
            <button type="button" className="primary-button takeoff-button" onClick={() => dispatch({ type: 'screen/takeoff' })}>
              <Rocket size={17} /><span>Вылет</span>
            </button>
          )}
        </div>
      )}
    </footer>
  )
}
