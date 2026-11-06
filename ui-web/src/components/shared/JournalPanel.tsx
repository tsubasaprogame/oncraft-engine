import { useState } from 'react'
import { ChevronDown, ChevronRight, Crosshair } from 'lucide-react'
import type { Dispatch, GameState } from '../../types'

type Quest = {
  id: string
  category: 'main' | 'side' | 'work' | 'done'
  title: string
  source: string
  description: string
  goal: string
  reward: string
  steps: [string, boolean][]
  target?: 'archive' | 'vega' | 'market'
  completed: boolean
}

const demoQuests: Quest[] = [
  { id: 'quiet-channel', category: 'main', title: 'Тихий канал', source: 'Главный Архив · Кел-Ан', description: 'Передать запечатанный пакет данных без посторонних наблюдателей.', goal: 'Поговорить с Кел-Ан в Главном Архиве', reward: 'Репутация Содружества', steps: [['Получить пакет данных', true], ['Прибыть в столичный сектор', true], ['Поговорить с начальницей Кел-Ан', false]], target: 'archive', completed: false },
  { id: 'vega-signal', category: 'main', title: 'Сигнал над Вегой', source: 'Бар «Дальний причал» · Гоббар', description: 'Найти источник исчезающего навигационного сигнала.', goal: 'Прибыть в систему Вега', reward: '1 800 кр.', steps: [['Услышать слух в баре', true], ['Прибыть в систему Вега', false], ['Найти источник сигнала', false]], target: 'vega', completed: false },
  { id: 'industrial-order', category: 'work', title: 'Промышленный заказ', source: 'Товарный рынок · брокер Ита', description: 'Доставить промышленные детали на столичный рынок.', goal: 'Передать груз брокеру Ите на рынке', reward: '640 кр.', steps: [['Получить список груза', true], ['Передать детали брокеру', false]], target: 'market', completed: false },
  { id: 'first-contract', category: 'done', title: 'Первый контракт', source: 'Космопорт · диспетчер Сев', description: 'Зарегистрировать корабль и получить доступ к столичному ангару.', goal: 'Контракт выполнен', reward: 'Получено', steps: [['Пришвартоваться в космопорте', true]], completed: true },
]

const categories: [Quest['category'], string][] = [['main', 'Основная линия'], ['side', 'Побочные дела'], ['work', 'Работа и поручения'], ['done', 'Завершённые']]

export function JournalPanel({ state, dispatch }: { state: GameState; dispatch: Dispatch }) {
  const [selectedId, setSelectedId] = useState('quiet-channel')
  const [trackedId, setTrackedId] = useState<string | null>('quiet-channel')
  const [hideCompleted, setHideCompleted] = useState(false)
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>({})
  if (state.runtime === 'live') return <p className="overlay-note">Игровой мир пока не передал активности и задания.</p>
  const selected = demoQuests.find((quest) => quest.id === selectedId) ?? demoQuests[0]
  const openTarget = (quest: Quest) => {
    if (quest.target === 'vega') dispatch({ type: 'overlay/open', overlay: 'map' })
    if (quest.target === 'market') {
      dispatch({ type: 'planet/mode', mode: 'market' })
      dispatch({ type: 'overlay/close' })
    }
    if (quest.target === 'archive') {
      dispatch({ type: 'planet/mode', mode: 'port' })
      dispatch({ type: 'overlay/close' })
      dispatch({ type: 'notice', message: 'Цель задания: Главный Архив' })
    }
  }
  const targetAvailable = selected.target === 'vega' || state.screen === 'planet'

  return (
    <div className="journal-layout">
      <aside className="journal-branches">
        <div className="journal-toolbar"><span>{demoQuests.filter((quest) => !quest.completed).length} активных ветки</span><button type="button" className="text-button" onClick={() => setHideCompleted((value) => !value)}>{hideCompleted ? 'Показать завершённые' : 'Скрыть завершённые'}</button></div>
        {categories.filter(([id]) => !(hideCompleted && id === 'done')).map(([id, title]) => {
          const quests = demoQuests.filter((quest) => quest.category === id)
          return <section key={id}>
            <button type="button" className="journal-category" aria-expanded={!collapsed[id]} onClick={() => setCollapsed((current) => ({ ...current, [id]: !current[id] }))}><span>{title}</span><span>{collapsed[id] ? <ChevronRight size={14} /> : <ChevronDown size={14} />}{quests.length}</span></button>
            {!collapsed[id] && (quests.length ? quests.map((quest) => <button type="button" className={`journal-quest ${selected.id === quest.id ? 'selected' : ''}`} key={quest.id} onClick={() => setSelectedId(quest.id)}><span>{trackedId === quest.id ? '◆' : '·'}</span><span>{quest.title}</span></button>) : <p className="journal-empty">В этой ветке пока нет заданий</p>)}
          </section>
        })}
      </aside>
      <section className="journal-detail">
        <span className="eyebrow">{selected.source}{selected.completed && <b className="journal-complete">Завершено</b>}</span>
        <h3>{selected.title}</h3><p>{selected.description}</p>
        <div className="journal-goal"><span>Текущая цель</span><strong>{selected.goal}</strong></div>
        <div className="journal-steps">{selected.steps.map(([step, done]) => <div className={done ? 'done' : ''} key={step}>{done ? '✓' : '○'} {step}</div>)}</div>
        <div className="journal-reward">Награда<b>{selected.reward}</b></div>
        {!selected.completed && <div className="facility-actions"><button type="button" className="text-button" onClick={() => setTrackedId(selected.id)}>{trackedId === selected.id ? '◆ Отслеживается' : 'Отслеживать'}</button><button type="button" className="text-button" disabled={!targetAvailable} title={targetAvailable ? undefined : 'Цель доступна после посадки на планету'} onClick={() => openTarget(selected)}><Crosshair size={14} />{targetAvailable ? 'Перейти к цели' : 'Цель на планете'}</button></div>}
      </section>
    </div>
  )
}
