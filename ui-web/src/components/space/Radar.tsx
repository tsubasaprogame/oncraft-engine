import type { SpaceTarget, TargetId } from '../../types'

interface RadarProps {
  targets: SpaceTarget[]
  targetHull?: Record<string, number>
  selectedId: TargetId | null
  onSelect: (targetId: TargetId) => void
}

export function Radar({ targets, targetHull = {}, selectedId, onSelect }: RadarProps) {
  return (
    <div className="radar" role="group" aria-label="Радар">
      <span className="radar-caption" aria-hidden="true">
        РАДАР · {targets.filter((target) => target.inRadar).length}
      </span>
      {targets.filter((target) => target.inRadar).map((target) => {
        const destroyed = target.targetType === 'ship' && (targetHull[target.id] ?? target.maxHull) <= 0
        return (
          <button
            key={target.id}
            type="button"
            className={`radar-target ${target.hostile ? 'hostile' : ''} ${selectedId === target.id ? 'selected' : ''} ${destroyed ? 'destroyed' : ''}`}
            style={{ left: `${target.x}%`, top: `${target.y}%` }}
            onClick={() => onSelect(target.id)}
            aria-label={destroyed ? `${target.name}: уничтожен` : `Выбрать ${target.name}`}
            aria-pressed={selectedId === target.id}
            disabled={destroyed}
            title={destroyed ? 'Цель уничтожена и недоступна' : undefined}
          />
        )
      })}
    </div>
  )
}
