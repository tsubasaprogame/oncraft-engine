import { BookOpen, Globe2, Menu, Navigation, Newspaper, PackageOpen, Search, Ship, UserRound } from 'lucide-react'
import type { Dispatch, GameState, OverlayId } from '../../types'

const items: { id: Exclude<OverlayId, null>; label: string; icon: typeof Ship; key?: string }[] = [
  { id: 'news', label: 'Новости', icon: Newspaper },
  { id: 'player', label: 'Пилот', icon: UserRound, key: 'P' },
  { id: 'search', label: 'Поиск', icon: Search, key: '/' },
  { id: 'ship', label: 'Корабль', icon: Ship },
  { id: 'inventory', label: 'Инвентарь', icon: PackageOpen, key: 'I' },
  { id: 'quests', label: 'Журнал', icon: BookOpen, key: 'J' },
  { id: 'map', label: 'Галактика', icon: Globe2, key: 'M' },
]

export function UtilityBar({ state, dispatch, onMenu }: { state: GameState; dispatch: Dispatch; onMenu: () => void }) {
  return (
    <nav className="utility-bar" aria-label="Основные разделы">
      <button type="button" className="menu-launcher" onClick={onMenu} aria-label="Открыть меню игры"><Menu size={16} /><span>Меню</span><span className="key">Esc</span></button>
      <div className="utility-actions">
        <div className="utility-links">
          {items.map((item) => {
            const Icon = item.icon
            return <button type="button" key={item.id} className={state.overlay === item.id ? 'active' : ''} aria-pressed={state.overlay === item.id} onClick={() => dispatch({ type: 'overlay/open', overlay: item.id })}><Icon size={14} /><span>{item.label}</span>{item.key && <span className="key">{item.key}</span>}</button>
          })}
        </div>
        {state.screen === 'space' && (
          <button
            type="button"
            className="end-turn-button utility-end-turn"
            aria-label="Завершить ход Space"
            onClick={() => dispatch({ type: 'turn/end' })}
          >
            <Navigation size={16} /><span>Завершить ход</span><span className="key">Space</span>
          </button>
        )}
      </div>
    </nav>
  )
}
