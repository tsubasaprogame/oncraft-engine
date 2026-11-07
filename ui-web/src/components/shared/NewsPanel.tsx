import { useState } from 'react'
import { BookOpen, ChevronDown } from 'lucide-react'
import type { GameState } from '../../types'
import type { NoteItem } from './notes'

const demoNews = [
  { id: 'news-vega-flights', time: '12:40', title: 'Транспортный совет ограничил рейсы в Вегу', detail: 'Торговым кораблям рекомендовано запрашивать сопровождение. Причина ограничений официально не раскрывается.' },
  { id: 'news-earth-parts', time: '11:15', title: 'На Земле открыт новый склад промышленных деталей', detail: 'Столичный рынок получил дополнительную партию. Торговцы ожидают стабилизации цен в ближайшие ходы.' },
  { id: 'news-archive-channels', time: '09:02', title: 'Архив завершил проверку каналов связи', detail: 'Начальница Кел-Ан подтвердила, что зарегистрированные пакеты данных доступны получателям.' },
]

export function NewsPanel({ state, notes, onAddNote }: { state: GameState; notes: NoteItem[]; onAddNote: (note: NoteItem) => void }) {
  const [expanded, setExpanded] = useState<string | null>(null)
  if (state.runtime === 'live') return <p className="overlay-note">Игровой мир пока не передал новостные сводки.</p>
  return (
    <div className="news-list">
      {demoNews.map((news) => {
        const open = expanded === news.id
        const saved = notes.some((note) => note.id === news.id)
        return (
          <article className={`news-item ${open ? 'open' : ''}`} key={news.id}>
            <button type="button" className="news-button" aria-expanded={open} onClick={() => setExpanded(open ? null : news.id)}>
              <span className="news-date">{news.time}</span><span className="news-title">{news.title}</span><ChevronDown size={16} />
            </button>
            {open && <div className="news-detail"><p>{news.detail}</p><button type="button" className="text-button" disabled={saved} aria-label={`В заметки: ${news.title}`} onClick={() => onAddNote({
              id: news.id, title: news.title, description: `Новости · ${news.time}`, reference: { kind: 'overlay', id: 'news' },
            })}><BookOpen size={14} />{saved ? 'В заметках' : 'В заметки'}</button></div>}
          </article>
        )
      })}
    </div>
  )
}
