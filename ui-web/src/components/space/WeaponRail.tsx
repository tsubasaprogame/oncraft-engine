import { demoTargets } from '../../data/demo'
import { CROSS_SYSTEM_REASON, DESTROYED_REASON, EMPTY_SLOT_REASON, NON_COMBAT_REASON, isCombatTarget } from '../../state/combat'
import type { Dispatch, SpaceTarget, TargetId, WeaponState } from '../../types'

interface WeaponRailProps {
  weapons: WeaponState[]
  activeSlot: number
  selectedTarget: TargetId | null
  targets?: SpaceTarget[]
  targetHull?: Record<string, number>
  onSelect: (slotIndex: number) => void
  dispatch: Dispatch
  externalCommands?: boolean
}

const damageTypeLabels = { energy: 'Энергетический', explosive: 'Взрывной' } as const

export function WeaponRail({ weapons, activeSlot, selectedTarget, targets = demoTargets, targetHull = {}, onSelect, dispatch, externalCommands = false }: WeaponRailProps) {
  const activeWeapon = weapons.find((weapon) => weapon.slotIndex === activeSlot)
  const selected = targets.find((target) => target.id === selectedTarget) ?? null
  const selectedDestroyed = selected && (targetHull[selected.id] ?? selected.maxHull) <= 0
  const targetReason = !selectedTarget
    ? 'Выберите цель, чтобы назначить оружие'
    : !selected
      ? CROSS_SYSTEM_REASON
      : !isCombatTarget(selected)
        ? NON_COMBAT_REASON
        : selectedDestroyed
          ? DESTROYED_REASON
          : null

  return (
    <>
      {activeWeapon && (
        <div
          className="weapon-range"
          style={{ width: `${activeWeapon.range / 10}px`, height: `${activeWeapon.range / 10}px` }}
          aria-hidden="true"
        />
      )}
      <div id="weapon-rail" className="weapon-rail" role="group" aria-label="Оружие">
        {!externalCommands && <div className="weapon-slots">
          {weapons.map((weapon) => {
            const target = targets.find((item) => item.id === weapon.targetId)
            const destroyed = target && (targetHull[target.id] ?? target.maxHull) <= 0
            const outOfRange = Boolean(target && !destroyed && target.distance > weapon.range)
            const damageType = damageTypeLabels[weapon.damageType]
            return (
              <button
                key={weapon.slotIndex}
                type="button"
                className={`weapon-slot ${activeSlot === weapon.slotIndex ? 'active' : ''}`}
                onClick={() => {
                  onSelect(weapon.slotIndex)
                  if (!weapon.moduleId) dispatch({ type: 'notice', message: EMPTY_SLOT_REASON })
                }}
                aria-label={`Слот ${weapon.slotIndex + 1} ${weapon.name} · Урон ${weapon.damage} · Дальность ${weapon.range} км · Инициатива ${weapon.initiative} · Тип: ${damageType} · Цель: ${destroyed ? 'уничтожена' : target?.name ?? 'не назначена'}`}
                aria-pressed={activeSlot === weapon.slotIndex}
              >
                <span className="weapon-slot-number">Слот {weapon.slotIndex + 1}</span>
                <strong>{weapon.name}</strong>
                <small>Урон {weapon.damage} · Дальность {weapon.range} км</small>
                <small>Инициатива {weapon.initiative} · {damageType}</small>
                <span className="weapon-target">Цель: {destroyed ? 'уничтожена' : target?.name ?? 'не назначена'}</span>
                {outOfRange && <span className="weapon-out-of-range">Вне дальности</span>}
              </button>
            )
          })}
        </div>}
        <div className="weapon-commands">
          {targetReason && <p id="weapon-target-required" className="weapon-command-reason">{targetReason}</p>}
          {!externalCommands && <>
          <button
            type="button"
            disabled={Boolean(targetReason)}
            aria-describedby={targetReason ? 'weapon-target-required' : undefined}
            onClick={() => selectedTarget && dispatch({ type: 'weapon/assignAll', targetId: selectedTarget, onlyUnassigned: false })}
          >
            Все на цель
          </button>
          <button
            type="button"
            disabled={Boolean(targetReason)}
            aria-describedby={targetReason ? 'weapon-target-required' : undefined}
            onClick={() => selectedTarget && dispatch({ type: 'weapon/assignAll', targetId: selectedTarget, onlyUnassigned: true })}
          >
            Неназначенные
          </button>
          <button type="button" onClick={() => dispatch({ type: 'weapon/clear', slotIndex: activeSlot })}>Снять</button>
          <button type="button" onClick={() => dispatch({ type: 'weapon/clearAll' })}>Снять все</button>
          </>}
        </div>
      </div>
    </>
  )
}
