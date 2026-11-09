import { useState } from 'react'
import type { ReactNode } from 'react'
import { Gauge } from 'lucide-react'
import type { Dispatch, GameState, TargetId } from '../types'
import { targetsForSystem } from '../data/demo'
import { ContextActions } from './space/ContextActions'
import { Radar } from './space/Radar'
import { WeaponRail } from './space/WeaponRail'

interface SpaceScreenProps {
  state: GameState
  dispatch: Dispatch
  weaponsOpen?: boolean
  activeSlot?: number
  onWeaponsOpenChange?: (open: boolean) => void
  onActiveSlotChange?: (slotIndex: number) => void
  variant?: 'full' | 'scene' | 'hud' | 'radar' | 'weapons'
  externalCommands?: boolean
  children?: ReactNode
}

export function SpaceScreen({
  state,
  dispatch,
  weaponsOpen,
  activeSlot: controlledSlot,
  onWeaponsOpenChange,
  onActiveSlotChange,
  variant = 'full',
  externalCommands = false,
  children,
}: SpaceScreenProps) {
  const [fallbackRailOpen, setFallbackRailOpen] = useState(false)
  const [fallbackActiveSlot, setFallbackActiveSlot] = useState(0)
  const railOpen = weaponsOpen ?? fallbackRailOpen
  const activeSlot = controlledSlot ?? fallbackActiveSlot
  const setRailOpen = onWeaponsOpenChange ?? setFallbackRailOpen
  const setActiveSlot = onActiveSlotChange ?? setFallbackActiveSlot
  const targets = targetsForSystem(state.systemId, state.targets)
  const selected = targets.find((target) => target.id === state.selectedTargetId) ?? null
  const routeTarget = targets.find((target) => target.id === state.route?.targetId)

  if (variant === 'radar') {
    return <Radar targets={targets} targetHull={state.targetHull} selectedId={state.selectedTargetId} onSelect={(targetId) => dispatch({ type: 'target/select', targetId })} />
  }
  if (variant === 'weapons') {
    return <WeaponRail weapons={state.weapons} activeSlot={activeSlot} selectedTarget={state.selectedTargetId} targets={targets} targetHull={state.targetHull} onSelect={setActiveSlot} dispatch={dispatch} externalCommands />
  }
  if (variant === 'hud') {
    return (
      <footer className="bottom-hud">
        <div className="ship-vitals">
          <span className="ship-avatar"><img src="./assets/player.png" alt="" /></span>
          <span className="vitals-copy">
            <span className="vitals-title"><strong>{state.shipName ?? '«Заводной»'}</strong><small>{state.runtime === 'live' ? 'LIVE · игровой мир' : 'MK II · рейнджер'}</small></span>
            <span className="meter-row">
              <span className="hull-icon" aria-hidden="true">H</span>
              <span className="meter" role="meter" aria-label="Корпус" aria-valuemin={0} aria-valuemax={100} aria-valuenow={state.hull}>
                <i style={{ width: `${state.hull}%` }} />
              </span>
              <b>{state.hull}</b>
            </span>
          </span>
        </div>
        <div className="hud-center">
          <div className="hud-route-status" aria-live="polite">
            {state.route ? (
              <><strong>Маршрут: {routeTarget?.name ?? state.route.targetId}</strong><small>{state.route.external ? 'Автопилот активен · движение выполняет игровой мир' : `Осталось: ${state.route.daysRemaining} ход.`}</small></>
            ) : (
              <><strong>Свободный полёт</strong><small>Выберите цель и постройте маршрут</small></>
            )}
          </div>
        </div>
        <div className="hud-flight-actions">
          <div className="speed-readout"><Gauge size={16} /><span><small>Скорость</small><b>{state.runtime === 'live' || state.route ? state.shipSpeed : 0} км/с</b></span></div>
        </div>
      </footer>
    )
  }

  const select = (targetId: TargetId) => dispatch({ type: 'target/select', targetId })
  const selectFromScene = (targetId: TargetId) => {
    dispatch({ type: 'target/select', targetId })
    if (railOpen) dispatch({ type: 'weapon/assign', slotIndex: activeSlot, targetId })
  }

  return (
    <section className="space-hud" aria-label={`Тактическая сцена системы ${state.systemId}`}>
      <div
        className={`space-viewport ${railOpen ? 'weapon-mode' : ''}`}
        role="group"
        aria-label="Объекты тактической сцены"
        onDoubleClick={(event) => {
          if (event.target !== event.currentTarget || state.runtime === 'live') return
          const defaultTarget = targets.find((target) => target.targetType === 'planet')
          if (defaultTarget) select(defaultTarget.id)
        }}
      >
        <div className="nebula nebula-a" />
        <div className="starfield stars-a" />
        <img className="sun-image" src="./assets/sol.png" alt="" />
        {state.route && routeTarget && (
          <svg className="route-line" viewBox="0 0 100 100" aria-label="Активный маршрут">
            <path d={`M${state.playerX ?? 32} ${state.playerY ?? 72} Q${((state.playerX ?? 32) + routeTarget.x) / 2} ${Math.min(state.playerY ?? 72, routeTarget.y) - 18} ${routeTarget.x} ${routeTarget.y}`} />
          </svg>
        )}
        {targets.map((target) => {
          const currentHull = state.targetHull[target.id] ?? target.maxHull
          const destroyed = target.targetType === 'ship' && currentHull <= 0
          const image = target.targetType === 'planet'
            ? './assets/habitable.png'
            : target.targetType === 'jump'
              ? './assets/sol.png'
              : target.hostile ? './assets/hull-mk3.png' : './assets/player.png'
          return (
            <button
              key={target.id}
              type="button"
              className={`space-object target-${target.id} ${selected?.id === target.id ? 'selected' : ''} ${destroyed ? 'destroyed' : ''}`}
              style={{ left: `${target.x}%`, top: `${target.y}%` }}
              onClick={() => selectFromScene(target.id)}
              aria-label={`Выбрать ${target.name}`}
              aria-pressed={selected?.id === target.id}
              disabled={destroyed}
              title={destroyed ? `${target.name}: уничтожен` : undefined}
            >
              <span className="target-brackets" />
              <img src={image} alt="" />
              <span className="object-label">
                <strong>{target.name}</strong>
                <small>{Math.round(target.distance).toLocaleString('ru-RU')} км</small>
                {target.targetType === 'ship' && <small className="target-hull">Корпус {currentHull} / {target.maxHull}</small>}
                {destroyed && <small className="target-destroyed">Уничтожен</small>}
              </span>
            </button>
          )
        })}
        <img
          className="player-ship"
          src="./assets/player.png"
          alt={`Корабль ${state.shipName ?? '«Заводной»'}`}
          style={state.runtime === 'live' ? { left: `${state.playerX ?? 50}%`, top: `${state.playerY ?? 50}%` } : undefined}
        />
        {!externalCommands && selected && <ContextActions target={selected} route={state.route} currentHull={state.targetHull[selected.id] ?? selected.maxHull} dispatch={dispatch} />}
        {!externalCommands && (
          <button
            type="button"
            className={`action-button weapon-toggle ${railOpen ? 'active' : ''}`}
            onClick={() => setRailOpen(!railOpen)}
            aria-expanded={railOpen}
            aria-controls="weapon-rail"
          >
            Оружие W
          </button>
        )}
        {children}
        {variant === 'full' && railOpen && (
          <WeaponRail
            weapons={state.weapons}
            activeSlot={activeSlot}
            selectedTarget={state.selectedTargetId}
            targets={targets}
            targetHull={state.targetHull}
            onSelect={setActiveSlot}
            dispatch={dispatch}
          />
        )}
      </div>
      {variant === 'full' && <Radar targets={targets} targetHull={state.targetHull} selectedId={state.selectedTargetId} onSelect={select} />}
    </section>
  )
}
