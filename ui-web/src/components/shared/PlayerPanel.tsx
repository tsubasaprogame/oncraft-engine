import { BookOpen, PackageOpen, Ship } from 'lucide-react'
import type { Dispatch, GameState, OverlayId } from '../../types'

const numberFormat = new Intl.NumberFormat('ru-RU')
const factionNames: Record<string, string> = {
  federation: 'Содружество',
  commonwealth: 'Содружество',
  rangers: 'Рейнджеры',
  pirates: 'Корсары',
  traders: 'Торговый союз',
  patrol: 'Патруль',
}

const factionName = (id: string) => factionNames[id] ?? id
  .split(/[_-]+/)
  .filter(Boolean)
  .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
  .join(' ')

const signed = (value: number) => value > 0 ? `+${value}` : value < 0 ? `−${Math.abs(value)}` : '0'
const monogram = (name: string) => {
  const parts = name.trim().split(/\s+/).filter(Boolean)
  return (parts.length > 1 ? parts.map((part) => part[0]).join('') : name.slice(0, 2)).toUpperCase() || '??'
}

export function PlayerPanel({ state, dispatch }: { state: GameState; dispatch: Dispatch }) {
  const profile = state.player
  const open = (overlay: Exclude<OverlayId, null>) => dispatch({ type: 'overlay/open', overlay })
  const shipName = state.shipName ?? 'Корабль не назначен'
  const location = state.locationName ?? state.systemId

  return (
    <div className="player-panel" data-testid="player-panel">
      <div className="player-panel-grid">
        <section className="player-identity" aria-label="Личное дело пилота">
          {profile ? (
            <>
              <div className="player-heading">
                <span className="player-monogram" aria-hidden="true">{monogram(profile.name)}</span>
                <div>
                  <h3>{profile.name}</h3>
                  <p>ID · {profile.id}</p>
                  <span className="player-profile-status">профиль активен</span>
                </div>
              </div>
              <h4 className="player-section-title">Текущая сводка</h4>
            </>
          ) : <p className="overlay-warning">Профиль пилота не передан</p>}
          <dl className="player-stats">
            <div><dt>Кредиты</dt><dd className="accent">{numberFormat.format(state.credits)} ₡</dd></div>
            <div><dt>Ход</dt><dd>{state.turn}</dd></div>
            <div><dt>Корабль</dt><dd>{shipName}</dd></div>
            <div>
              <dt>Корпус</dt>
              <dd>{state.hull} %</dd>
              <span className="player-hull-track" role="meter" aria-label="Корпус пилота" aria-valuemin={0} aria-valuemax={100} aria-valuenow={state.hull}>
                <span style={{ width: `${Math.max(0, Math.min(100, state.hull))}%` }} />
              </span>
            </div>
            <div className="wide"><dt>Текущая позиция</dt><dd>{location}</dd></div>
          </dl>
        </section>

        <section className="player-reputation" aria-labelledby="player-reputation-title">
          <h4 className="player-section-title" id="player-reputation-title">Репутация</h4>
          {profile && Object.keys(profile.reputation).length > 0 ? (
            <div className="player-reputation-list">
              {Object.entries(profile.reputation).map(([factionId, value]) => (
                <article className="player-reputation-row" key={factionId}>
                  <div className="player-reputation-heading">
                    <span>{factionName(factionId)}</span>
                    <strong className={value < 0 ? 'negative' : ''}>{signed(value)}</strong>
                  </div>
                  <div className="player-reputation-track" aria-hidden="true">
                    <span
                      className={value < 0 ? 'negative' : ''}
                      style={value < 0
                        ? { right: '50%', width: `${Math.min(50, Math.abs(value) / 2)}%` }
                        : { left: '50%', width: `${Math.min(50, value / 2)}%` }}
                    />
                  </div>
                  <div className="player-reputation-scale"><span>−100</span><span>0</span><span>+100</span></div>
                </article>
              ))}
            </div>
          ) : <p className="player-empty">Репутационных связей пока нет.</p>}
          <nav className="player-quick-links" aria-label="Связанные разделы">
            <button type="button" onClick={() => open('ship')}><Ship size={17} />Корабль</button>
            <button type="button" onClick={() => open('inventory')}><PackageOpen size={17} />Инвентарь</button>
            <button type="button" onClick={() => open('quests')}><BookOpen size={17} />Журнал</button>
          </nav>
        </section>
      </div>
      <footer className="player-panel-footer"><span>Данные текущего профиля</span><span>P · открыть / Esc · закрыть</span></footer>
    </div>
  )
}
