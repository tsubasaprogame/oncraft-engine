import { useMemo, useState } from 'react'
import { BookOpen, ChevronRight, Map, Newspaper, PackageOpen, Search, Ship, Trash2 } from 'lucide-react'
import type { Dispatch, GameState, OverlayId } from '../../types'
import type { NoteItem } from './notes'
import { openReference } from './notes'

interface SearchPanelProps {
  state: GameState
  dispatch: Dispatch
  notes: NoteItem[]
  onAddNote: (note: NoteItem) => void
  onRemoveNote: (id: string) => void
}

const overlayResult = (id: string, title: string, description: string, overlay: Exclude<OverlayId, null>, keywords: string): NoteItem & { keywords: string } => ({
  id, title, description, reference: { kind: 'overlay', id: overlay }, keywords,
})

export function SearchPanel({ state, dispatch, notes, onAddNote, onRemoveNote }: SearchPanelProps) {
  const [query, setQuery] = useState('')
  const items = useMemo(() => {
    const results: (NoteItem & { keywords: string })[] = [
      overlayResult('player-ship', state.shipName ?? 'Корабль', 'Корабль · оснащение и трюм', 'ship', 'корабль модули трюм'),
      overlayResult('player-inventory', 'Инвентарь', 'Корабль · груз и снаряжение', 'inventory', 'инвентарь груз предметы'),
      overlayResult('player-journal', 'Журнал заданий', 'Раздел · ветки и цели', 'quests', 'журнал миссии задания'),
      overlayResult('news', 'Новости', 'Информационная сеть', 'news', 'новости сводки'),
    ]
    const jump = state.targets.find((target) => target.systemId === state.systemId && target.targetType === 'jump')
    if (jump) results.push(overlayResult(`system-${jump.destinationSystem}`, jump.name, 'Система · точка перехода', 'map', 'галактика система маршрут'))
    for (const target of state.targets.filter((candidate) => candidate.systemId === state.systemId && candidate.targetType !== 'jump')) {
      results.push({
        id: `target-${target.id}`, title: target.name, description: `${target.kind} · текущая система`,
        reference: { kind: 'target', id: target.id }, keywords: `${target.name} ${target.kind} ${target.faction}`,
      })
    }
    if (state.screen === 'planet') {
      for (const facility of state.facilities ?? []) results.push({
        id: `facility-${facility.id}`, title: facility.name, description: `Заведение · ${facility.kind}`,
        reference: { kind: 'facility', id: facility.id }, keywords: `${facility.name} ${facility.kind} планета`,
      })
      for (const [id, title] of [['equipment', 'Оборудование'], ['market', 'Товарный рынок'], ['port', 'Космопорт']] as const) results.push({
        id: `planet-${id}`, title, description: 'Раздел · текущая планета', reference: { kind: 'planetMode', id }, keywords: `${title} планета здание`,
      })
    }
    return results
  }, [state])
  const normalized = query.trim().toLocaleLowerCase('ru-RU')
  const found = items.filter((item) => `${item.title} ${item.description} ${item.keywords}`.toLocaleLowerCase('ru-RU').includes(normalized))

  const noteButton = (item: NoteItem) => notes.some((note) => note.id === item.id)
    ? <span className="note-saved" aria-label={`Сохранено: ${item.title}`}>◆</span>
    : <button type="button" className="icon-button" aria-label={`В заметки: ${item.title}`} onClick={() => onAddNote({ id: item.id, title: item.title, description: item.description, reference: item.reference })}><BookOpen size={15} /></button>

  return (
    <div className="search-panel">
      <label className="search-box"><Search size={18} /><input autoFocus type="search" aria-label="Поиск" placeholder="Место, система или раздел…" value={query} onChange={(event) => setQuery(event.target.value)} /><span className="key">/</span></label>
      <div className="search-results" aria-label="Результаты поиска">
        {found.map((item) => (
          <div className="search-result-row" key={item.id}>
            <button type="button" className="search-result" onClick={() => openReference(item.reference, state, dispatch)}>
              <span><strong>{item.title}</strong><small>{item.description}</small></span><span>Открыть<ChevronRight size={14} /></span>
            </button>
            {noteButton(item)}
          </div>
        ))}
        {!found.length && <p className="search-empty">Ничего не найдено. Попробуйте название цели, корабля или раздела.</p>}
      </div>
      <section className="notes-section" aria-label="Заметки">
        <div className="panel-heading"><span className="eyebrow">Заметки · {notes.length}</span><BookOpen size={15} /></div>
        {notes.map((note) => (
          <div className="note-row" key={note.id}>
            <button type="button" onClick={() => openReference(note.reference, state, dispatch)}><strong>{note.title}</strong><small>{note.description}</small></button>
            <button type="button" className="icon-button" aria-label={`Удалить заметку: ${note.title}`} onClick={() => onRemoveNote(note.id)}><Trash2 size={14} /></button>
          </div>
        ))}
        {!notes.length && <p className="command-hint">Сохраняйте найденные места и новости, чтобы вернуться к ним позже.</p>}
      </section>
      <span className="search-icons" aria-hidden="true"><Ship size={1} /><PackageOpen size={1} /><Map size={1} /><Newspaper size={1} /></span>
    </div>
  )
}
