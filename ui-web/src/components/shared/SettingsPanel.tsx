import { useState } from 'react'
import type { InterfacePreferences } from '../../ui/useInterfacePreferences'

interface SettingsPanelProps {
  preferences: InterfacePreferences
  onChange: <Key extends keyof InterfacePreferences>(key: Key, value: InterfacePreferences[Key]) => void
}

type Tab = 'interface' | 'graphics' | 'audio'

export function SettingsPanel({ preferences, onChange }: SettingsPanelProps) {
  const [tab, setTab] = useState<Tab>('interface')
  return (
    <div className="settings-layout">
      <aside className="settings-tabs" aria-label="Разделы настроек">
        {([['interface', 'Интерфейс'], ['graphics', 'Графика'], ['audio', 'Звук']] as const).map(([id, label]) => <button type="button" key={id} className={tab === id ? 'active' : ''} aria-pressed={tab === id} onClick={() => setTab(id)}>{label}</button>)}
      </aside>
      <div className="settings-section">
        {tab === 'interface' && <>
          <h3>Интерфейс</h3><p className="settings-intro">Изменения применяются сразу и сохраняются локально.</p>
          <label className="settings-row"><span>Масштаб интерфейса<small>Единый размер панелей и текста</small></span><select aria-label="Масштаб интерфейса" value={preferences.scale} onChange={(event) => onChange('scale', Number(event.target.value) as InterfacePreferences['scale'])}>{[90, 100, 110, 125].map((value) => <option key={value} value={value}>{value}%</option>)}</select></label>
          <label className="settings-row"><span>Игровые подсказки<small>Горячие клавиши и пояснения проекций</small></span><input aria-label="Игровые подсказки" type="checkbox" checked={preferences.hints} onChange={(event) => onChange('hints', event.target.checked)} /></label>
          <label className="settings-row"><span>Уменьшить анимацию<small>Отключить перелёты и декоративное вращение</small></span><input aria-label="Уменьшить анимацию" type="checkbox" checked={preferences.reducedMotion} onChange={(event) => onChange('reducedMotion', event.target.checked)} /></label>
        </>}
        {tab === 'graphics' && <>
          <h3>Графика</h3><p className="settings-intro">Только параметры, которые браузерный HUD может применить напрямую.</p>
          <label className="settings-row"><span>Яркость интерфейса<small>Не изменяет яркость игрового мира</small></span><input aria-label="Яркость интерфейса" type="range" min="70" max="130" value={preferences.brightness} onChange={(event) => onChange('brightness', Number(event.target.value))} /></label>
          <p className="overlay-note">Разрешение, полноэкранный режим и качество 3D управляются игровым клиентом, а не этим HUD.</p>
        </>}
        {tab === 'audio' && <>
          <h3>Звук</h3><p className="settings-intro">Аудиоканал игрового мира пока не подключён к Web HUD.</p>
          {['Общая громкость', 'Музыка', 'Эффекты и интерфейс'].map((label) => <label className="settings-row" key={label}><span>{label}<small>Недоступно до подключения audio API</small></span><input aria-label={label} type="range" min="0" max="100" value="80" disabled readOnly /></label>)}
        </>}
      </div>
    </div>
  )
}
