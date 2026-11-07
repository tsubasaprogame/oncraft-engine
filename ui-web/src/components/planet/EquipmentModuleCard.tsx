import { Crosshair, Radar, Rocket } from 'lucide-react'
import type { EquipmentModule } from '../../types'

const slotLabels: Record<EquipmentModule['slot'], string> = {
  weapon: 'Оружие',
  scanner: 'Сканер',
  engine: 'Двигатель',
}

const slotIcons = {
  weapon: Crosshair,
  scanner: Radar,
  engine: Rocket,
}

export function EquipmentModuleCard({ module, idPrefix, credits }: {
  module: EquipmentModule
  idPrefix: string
  credits: number
}) {
  const Icon = slotIcons[module.slot]
  const tooltipId = `${idPrefix}-preview`
  const affordable = credits >= module.price
  const missingCredits = Math.max(0, module.price - credits)
  return (
    <>
      <span className="equipment-card-icon"><Icon size={38} strokeWidth={1.25} /></span>
      <strong>{module.name}</strong>
      <b>{module.price} кр.</b>
      <span id={tooltipId} className="equipment-card-tooltip" role="tooltip">
        <strong>{module.name}</strong>
        <small>{slotLabels[module.slot]} · состояние {module.condition}% · склад {module.stock}</small>
        {Object.entries(module.stats).map(([label, value]) => (
          <span className="equipment-tooltip-stat" key={label}><span>{label}</span><b>{value}</b></span>
        ))}
        <b>{module.price.toLocaleString('ru-RU')} кр.</b>
        <small>{affordable ? 'Подходит любому кораблю' : `Не хватает кредитов: ${missingCredits}`}</small>
      </span>
    </>
  )
}
