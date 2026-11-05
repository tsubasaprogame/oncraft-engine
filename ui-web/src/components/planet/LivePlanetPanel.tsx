import { Building2, LogOut, Rocket } from 'lucide-react'
import type { Dispatch, GameState } from '../../types'

export function LivePlanetPanel({ state, dispatch }: { state: GameState; dispatch: Dispatch }) {
  return (
    <section className="planet-screen" aria-label="Планетарный интерфейс">
      <div className="market-heading">
        <span className="eyebrow">LIVE · текущая позиция</span>
        <h1>{state.locationName ?? state.systemId}</h1>
        <p>{state.currentFacilityId ? 'Корабль в заведении. Для взлёта сначала будет выполнен выход.' : 'Выберите заведение или вернитесь в космос.'}</p>
      </div>
      <div className="facility-list" aria-label="Доступные места на планете">
        {(state.facilities ?? []).map((facility) => (
          <button
            key={facility.id}
            type="button"
            className={`facility-button ${state.currentFacilityId === facility.id ? 'active' : ''}`}
            disabled={state.currentFacilityId === facility.id}
            onClick={() => dispatch({ type: 'facility/enter', facilityId: facility.id })}
          >
            <span className="facility-icon"><Building2 size={20} /></span>
            <span><strong>{facility.name}</strong><small>{facility.kind}</small></span>
          </button>
        ))}
      </div>
      {state.currentFacilityId && (
        <button type="button" className="action-button" onClick={() => dispatch({ type: 'facility/leave' })}>
          <LogOut size={16} />Покинуть заведение
        </button>
      )}
      {!state.facilities?.length && !state.currentFacilityId && <p className="command-hint">Список заведений не передан игровым миром.</p>}
      <span className="sr-only"><Rocket size={16} />Взлёт доступен в командах планеты</span>
    </section>
  )
}
