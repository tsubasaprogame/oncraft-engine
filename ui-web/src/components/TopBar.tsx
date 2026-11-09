import type { ReactNode } from 'react'
import { CalendarDays, Coins, Fuel, HeartPulse, Rocket, ShieldCheck } from 'lucide-react'
import type { GameState } from '../types'

interface TopBarProps {
  state: GameState
  variant?: 'full' | 'resources'
  resources?: ReactNode
}

function ResourceStrip({ state }: { state: GameState }) {
  return (
    <div className="resource-strip" role="region" aria-label="Ресурсы игрока">
      <span className="resource" title="Кредиты"><Coins size={16} /><b>{state.credits.toLocaleString('ru-RU')}</b></span>
      <span className="resource" title="Топливо"><Fuel size={16} /><b>{state.runtime === 'live' ? '—' : `${state.fuel} / 60`}</b></span>
      <span className="resource" title="Корпус корабля"><HeartPulse size={16} /><b>{state.hull}%</b></span>
      <span className="resource" title="Снижение урона"><ShieldCheck size={16} /><b>{state.damageReduction}%</b></span>
      <span className="resource date-resource" title="Игровой ход"><CalendarDays size={16} /><b>Ход {state.turn}</b></span>
    </div>
  )
}

export function TopBar({ state, variant = 'full', resources }: TopBarProps) {
  if (variant === 'resources') return <ResourceStrip state={state} />
  const systemName = state.systemId === 'sol' ? 'Сол' : state.systemId === 'vega' ? 'Вега' : state.systemId

  return (
    <header className="topbar">
      <div className="brand" aria-label="OnCraft">
        <span className="brand-mark"><Rocket size={20} strokeWidth={1.7} /></span>
        <span className="brand-name">ONCRAFT</span>
        <span className="brand-build">{state.runtime === 'live' ? 'LIVE HUD' : 'LOCAL DEMO'}</span>
      </div>

      <div className="topbar-location">
        <span className="eyebrow">Текущая позиция</span>
        <strong>{state.screen === 'space' ? `Система ${systemName} · свободное пространство` : state.locationName ?? systemName}</strong>
      </div>

      {resources ?? <ResourceStrip state={state} />}
    </header>
  )
}
