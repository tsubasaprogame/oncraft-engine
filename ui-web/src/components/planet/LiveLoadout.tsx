import { Wrench } from 'lucide-react'
import { displayId } from '../../runtime/snapshotMapper'
import type { GameState } from '../../types'

export function LiveLoadout({ state }: { state: GameState }) {
  return (
    <section className="equipment-layout" aria-label="Комплектация корабля">
      <aside className="equipment-filters">
        <span className="eyebrow">LIVE · {state.shipName ?? 'Корабль'}</span>
        <h1>Комплектация</h1>
        <p>Только чтение текущего снимка. Установка модулей появится после расширения render-api.</p>
      </aside>
      <section className="equipment-catalogue">
        <div className="equipment-section-heading"><div><span className="eyebrow">Установленные модули</span><h2>{state.modules.length} позиций</h2></div></div>
        <div className="equipment-grid">
          {state.modules.map((module, index) => (
            <div key={`${module.id}-${module.name}-${index}`} className="equipment-card">
              <span className="equipment-card-icon"><Wrench size={21} /></span>
              <strong>{displayId(module.id)}</strong>
              <span className="equipment-slot">{module.slot}</span>
              <span className="equipment-card-meta"><span>Состояние {module.condition}%</span></span>
            </div>
          ))}
        </div>
        {!state.modules.length && <p className="command-hint">Игровой мир не передал установленные модули.</p>}
      </section>
    </section>
  )
}
