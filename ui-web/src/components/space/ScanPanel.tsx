import { ScanSearch } from 'lucide-react'
import { targetInSystem } from '../../data/demo'
import { scanTarget } from '../../state/scan'
import type { GameState } from '../../types'

export function ScanPanel({ state }: { state: GameState }) {
  const target = targetInSystem(state.systemId, state.selectedTargetId, state.targets)

  if (!target) {
    return <p className="overlay-note">Цель для сканирования не выбрана</p>
  }

  const result = scanTarget(state.scannerPower, target)

  return (
    <div className="scan-layout">
      <header className="scan-target-heading">
        <span className="scan-icon"><ScanSearch size={28} /></span>
        <div>
          <span className="eyebrow">{target.kind} · {target.faction}</span>
          <h3>{target.name}</h3>
        </div>
      </header>
      <dl className="data-list scan-power">
        <div><dt>Дистанция</dt><dd>{target.distance.toLocaleString('ru-RU')} км</dd></div>
        <div><dt>Мощность сканера</dt><dd>{state.scannerPower}</dd></div>
        <div><dt>Требуемая мощность</dt><dd>{result.requiredPower}</dd></div>
      </dl>

      {result.status === 'blocked' ? (
        <p className="scan-blocked" role="alert">{result.reason}</p>
      ) : (
        <div className="scan-results">
          <section>
            <h4>Модули</h4>
            <ul>{result.modules.length ? result.modules.map((module) => <li key={module}>{module}</li>) : <li>Не обнаружено</li>}</ul>
          </section>
          <section>
            <h4>Груз</h4>
            <ul>{result.cargo.length ? result.cargo.map((cargo) => <li key={cargo}>{cargo}</li>) : <li>Не обнаружено</li>}</ul>
          </section>
        </div>
      )}
    </div>
  )
}
